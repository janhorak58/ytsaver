package cz.jan.ytsaver

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import cz.jan.ytsaver.download.DownloadService
import cz.jan.ytsaver.download.Downloads
import cz.jan.ytsaver.download.YtDlpUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class YtSaverApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        // A small JSON file; the UI needs the restored queue and results right away.
        Downloads.init(this)
        // The first init unpacks ~50 MB of Python and FFmpeg, so keep it off the main thread.
        // Both init() calls are synchronized and idempotent; the download worker calls
        // ensureYtDlp() again and simply blocks until this finishes.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ensureYtDlp(this@YtSaverApp)
                DownloadService.cleanupLeftovers(this@YtSaverApp)
                YtDlpUpdater.init(this@YtSaverApp)
                YtDlpUpdater.update(this@YtSaverApp, auto = true)
            } catch (e: Exception) {
                Log.e(TAG, "youtubedl-android init failed", e)
            }
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                // In the foreground a dataSync service may start: resume jobs left by a killed
                // process or by the Android 15 background time limit, and check for updates.
                DownloadService.resumePending(activity)
                YtDlpUpdater.autoUpdateAsync(activity)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Průběh stahování", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, "Dokončená stahování", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    companion object {
        private const val TAG = "YtSaverApp"
        const val CHANNEL_PROGRESS = "download_progress"
        const val CHANNEL_RESULT = "download_result"

        fun ensureYtDlp(context: Context) {
            YoutubeDL.getInstance().init(context.applicationContext)
            FFmpeg.getInstance().init(context.applicationContext)
        }
    }
}
