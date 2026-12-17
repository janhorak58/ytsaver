package cz.jan.ytsaver.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cz.jan.ytsaver.search.DownloadTarget
import cz.jan.ytsaver.search.YouTubeSearch

/**
 * The in-app m.youtube.com browser. Hoisted above the tabs so the page, its history and
 * login survive tab switches; the WebView itself is created on first use.
 *
 * Rotation and other configuration changes don't recreate MainActivity (see `configChanges`
 * in the manifest), so the WebView, a playing video and a fullscreen video simply stay.
 * After process death the back history is restored from [saveState].
 */
@Stable
class BrowserState(private val activity: Activity, savedState: Bundle? = null) {
    /** Current page URL, updated on every SPA navigation via doUpdateVisitedHistory. */
    var url by mutableStateOf<String?>(null)
        private set
    var canGoBack by mutableStateOf(false)
        private set

    /** Why the page could not be shown, with a retry button over it; null when it loaded. */
    var loadError by mutableStateOf<String?>(null)
        private set

    /** The renderer crashed twice in a row; no WebView is shown until the user retries. */
    var crashed by mutableStateOf(false)
        private set

    /** Bumped when the renderer died and the WebView had to be replaced. */
    var generation by mutableIntStateOf(0)
        private set

    /** A video is shown fullscreen over the whole window. */
    var fullscreen by mutableStateOf(false)
        private set

    /** Id of the video on the current page, or null when not on a /watch or /shorts page. */
    val videoId: String? get() = YouTubeSearch.videoId(url)

    private var created: WebView? = null
    private var pendingState: Bundle? = savedState
    private var pendingUrl: String? = null
    private var failedUrl: String? = null
    private var lastCrashAt = 0L

    // document.title arrives after the pushState URL change, so remember which page it is for.
    private var pageTitle: String? = null
    private var pageTitleUrl: String? = null

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    val webView: WebView
        get() = created ?: createWebView().also { created = it }

    fun currentTarget(): DownloadTarget? {
        val id = videoId ?: return null
        val title = pageTitle
            ?.takeIf { YouTubeSearch.videoId(pageTitleUrl) == id }
            ?.removeSuffix(" - YouTube")?.trim()
            ?.takeIf { it.isNotEmpty() && it != "YouTube" } ?: id
        return DownloadTarget(YouTubeSearch.watchUrl(id), title, YouTubeSearch.thumbnailUrl(id))
    }

    fun goBack() {
        created?.goBack()
    }

    /** Reloads the page, or retries the load that failed. */
    fun reload() {
        if (crashed) {
            crashed = false
            loadError = null
            pendingUrl = HOME // the next composition creates a fresh WebView
            return
        }
        val view = created ?: return
        val retry = failedUrl.takeIf { loadError != null }
        loadError = null
        if (retry != null) view.loadUrl(retry) else view.reload()
    }

    fun resume() {
        created?.onResume()
    }

    /** Stops the playing video, then suspends the page. */
    fun pause() {
        val view = created ?: return
        view.evaluateJavascript(PAUSE_MEDIA_JS, null)
        view.onPause()
    }

    fun exitFullscreen() {
        val callback = customViewCallback
        hideCustomView()
        callback?.onCustomViewHidden()
    }

    fun destroy() {
        exitFullscreen()
        created?.destroy()
        created = null
    }

    /** Back history for the saved instance state; just the URL when the history is too big. */
    fun saveState(): Bundle? {
        val view = created ?: return pendingState
        val out = Bundle()
        url?.let { out.putString(KEY_URL, it) }
        val history = Bundle()
        if (view.saveState(history) != null && history.parcelSize() <= MAX_HISTORY_BYTES) {
            out.putBundle(KEY_HISTORY, history)
        }
        return out
    }

    private fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        val window = activity.window
        val decor = window.decorView as ViewGroup
        view.setBackgroundColor(android.graphics.Color.BLACK)
        decor.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        customView = view
        customViewCallback = callback
        fullscreen = true
        WindowCompat.getInsetsController(window, decor).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun hideCustomView() {
        val view = customView ?: return
        val window = activity.window
        val decor = window.decorView as ViewGroup
        decor.removeView(view)
        customView = null
        customViewCallback = null
        fullscreen = false
        WindowCompat.getInsetsController(window, decor).show(WindowInsetsCompat.Type.systemBars())
    }

    /** The renderer crashed or was killed: drop the dead WebView instead of crashing the app. */
    private fun onRendererGone(view: WebView) {
        if (view === created) {
            hideCustomView()
            created = null
            val now = SystemClock.elapsedRealtime()
            if (now - lastCrashAt < CRASH_LOOP_MS) {
                // The page crashes the renderer again right away: don't reload it in a loop.
                crashed = true
                loadError = "Stránka YouTube opakovaně spadla."
            } else {
                pendingUrl = url
                loadError = null
            }
            lastCrashAt = now
            url = null
            canGoBack = false
            generation++
        }
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView() = WebView(activity).apply {
        // AndroidView otherwise sets WRAP_CONTENT, for which WebView resolves CSS vh to 0: the
        // EU cookie consent dialog (max-height: 80vh) then collapses and blocks the whole page.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Spot.Background.toArgb())
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // The WebView agent ("; wv", "Version/4.0") gets a degraded or app-nagging page;
        // present the same agent as mobile Chrome.
        settings.userAgentString = settings.userAgentString
            .replace("; wv", "")
            .replace(" Version/4.0", "")
        webViewClient = object : WebViewClient() {
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                this@BrowserState.url = url
                canGoBack = view.canGoBack()
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                loadError = null
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                failedUrl = request.url.toString()
                loadError = error.description?.toString()?.takeIf { it.isNotBlank() } ?: "Neznámá chyba"
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onRendererGone(view)
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val uri = request.url
                if (uri.scheme != "http" && uri.scheme != "https") return true // intent:, vnd.youtube:
                if (isInternal(uri.host)) return false
                openExternally(uri)
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                showCustomView(view, callback)
            }

            override fun onHideCustomView() {
                hideCustomView()
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                pageTitle = title
                pageTitleUrl = view.url
            }
        }
        val saved = pendingState
        pendingState = null
        val restored = saved?.getBundle(KEY_HISTORY)?.let { restoreState(it) } != null
        if (!restored) loadUrl(pendingUrl ?: saved?.getString(KEY_URL) ?: HOME)
        pendingUrl = null
    }

    private fun openExternally(uri: Uri) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            // No browser installed: stay on the page.
        }
    }

    companion object {
        private const val HOME = "https://m.youtube.com"
        private const val PAUSE_MEDIA_JS = "document.querySelectorAll('video,audio').forEach(function(m){m.pause()})"
        private const val KEY_URL = "url"
        private const val KEY_HISTORY = "history"
        /** Keeps the saved instance state well below the binder transaction limit. */
        private const val MAX_HISTORY_BYTES = 64 * 1024
        private const val CRASH_LOOP_MS = 30_000L

        /** Saves the back history across process death; restores into a new [BrowserState]. */
        fun saver(activity: Activity) = Saver<BrowserState, Bundle>(
            save = { it.saveState() },
            restore = { BrowserState(activity, it) },
        )

        /** YouTube itself plus Google sign-in and the EU cookie consent pages it redirects to. */
        private fun isInternal(host: String?): Boolean {
            if (host == null) return false
            return listOf("youtube.com", "youtu.be", "google.com").any { host == it || host.endsWith(".$it") }
        }

        private fun Bundle.parcelSize(): Int {
            val parcel = Parcel.obtain()
            return try {
                parcel.writeBundle(this)
                parcel.dataSize()
            } finally {
                parcel.recycle()
            }
        }
    }
}

@Composable
fun YouTubeBrowser(state: BrowserState, modifier: Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(state, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> state.resume()
                Lifecycle.Event.ON_PAUSE -> state.pause()
                else -> Unit
            }
        }
        // Replays ON_RESUME when the tab is opened in a resumed activity.
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            state.pause() // leaving the tab or the YouTube mode
        }
    }
    BackHandler(enabled = state.canGoBack) { state.goBack() }
    // Declared last, so it wins over going back in the page history.
    BackHandler(enabled = state.fullscreen) { state.exitFullscreen() }
    Box(modifier) {
        val error = state.loadError
        if (error != null) {
            LoadError(error, onRetry = state::reload)
        } else if (!state.crashed) {
            // A new WebView after a renderer crash.
            key(state.generation) {
                AndroidView(
                    factory = {
                        // The same WebView is re-attached each time the tab is shown.
                        state.webView.also { (it.parent as? ViewGroup)?.removeView(it) }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** Replaces WebView's own error page, which has no way to reload. */
@Composable
private fun LoadError(detail: String, onRetry: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Spot.Background)
            .padding(32.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "YouTube se nepodařilo načíst",
            style = MaterialTheme.typography.titleMedium,
            color = Spot.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = Spot.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(containerColor = Spot.Green, contentColor = Color.Black),
        ) { Text("Zkusit znovu") }
    }
}
