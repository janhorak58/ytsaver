package cz.jan.ytsaver

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class YtSaverApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        // The first init unpacks ~50 MB of Python and FFmpeg, so keep it off the main thread.
        // Both init() calls are synchronized and idempotent; the download worker calls
        // ensureYtDlp() again and simply blocks until this finishes.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { ensureYtDlp(this@YtSaverApp) }
                .onFailure { Log.e(TAG, "youtubedl-android init failed", it) }
        }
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
