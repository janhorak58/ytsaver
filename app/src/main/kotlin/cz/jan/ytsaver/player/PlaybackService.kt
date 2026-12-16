package cz.jan.ytsaver.player

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.AsyncFunction
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import cz.jan.ytsaver.MainActivity
import cz.jan.ytsaver.R
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Holds the ExoPlayer in a MediaSessionService (foreground type mediaPlayback), so playback
 * survives the screen turning off and the activity closing. Media3 provides the media
 * notification, lock-screen and Bluetooth/headset controls from the session.
 *
 * The queue is saved as it changes and restored when the service starts again: paused when the
 * app opens, playing when a headset, car or the leftover notification asks to play.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var queue: QueueStore
    private val loader = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
    private val handler = Handler(Looper.getMainLooper())

    /** The queue saved by the previous process, loading; null once applied or handed to Media3. */
    private var restore: ListenableFuture<RestoredQueue?>? = null

    /** Until the saved queue had its chance, the still empty player must not overwrite it. */
    private var restoring = true

    override fun onCreate() {
        super.onCreate()
        queue = QueueStore(this)
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            // Keeps the CPU awake while rebuffering with the screen off (local files only).
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.setShuffleOrder(StartFirstShuffleOrder.create(0, C.INDEX_UNSET))
        player.addListener(playerListener)
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(sessionCallback)
            .build()
        val f = loadQueue()
        restore = f
        f.addListener({ onRestoreLoaded(f) }, ContextCompat.getMainExecutor(this))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A media button (headset, car, the leftover notification's Play) can start this service
        // as a foreground service in a fresh process. With nothing to play, Media3 never posts a
        // notification, and the system kills the app for not calling startForeground in time.
        if (intent?.action == Intent.ACTION_MEDIA_BUTTON && player.mediaItemCount == 0) {
            if (!queue.hasQueue()) {
                stopSelfSafely(stop = true)
                return START_NOT_STICKY
            }
            handler.removeCallbacks(foregroundCheck)
            handler.postDelayed(foregroundCheck, FOREGROUND_CHECK_MS)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        handler.removeCallbacks(foregroundCheck)
        handler.removeCallbacks(skipBroken)
        if (!restoring) queue.save(player, includeQueue = true)
        loader.shutdownNow()
        player.release()
        session?.release()
        session = null
        super.onDestroy()
    }

    private fun loadQueue(): ListenableFuture<RestoredQueue?> =
        loader.submit(Callable<RestoredQueue?> { queue.load(this) })

    /** Restores the saved queue paused (without preparing) when the service starts empty. */
    private fun onRestoreLoaded(f: ListenableFuture<RestoredQueue?>) {
        if (restore !== f) return // handed to a playback resumption request instead
        restore = null
        val saved = runCatching { Futures.getDone(f) }.getOrNull()
        if (saved != null && player.mediaItemCount == 0) {
            player.shuffleModeEnabled = saved.shuffle
            player.repeatMode = saved.repeatMode
            player.setMediaItems(saved.items.mediaItems, saved.items.startIndex, saved.items.startPositionMs)
        }
        finishRestoring()
    }

    private fun finishRestoring() {
        if (!restoring) return
        restoring = false
        // Anything the user queued meanwhile was not saved yet.
        if (player.mediaItemCount > 0) queue.save(player, includeQueue = true)
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val f = restore ?: loadQueue()
            restore = null
            return Futures.transformAsync(
                f,
                AsyncFunction<RestoredQueue?, MediaItemsWithStartPosition> { saved ->
                    finishRestoring()
                    if (saved == null) {
                        handler.removeCallbacks(foregroundCheck)
                        foregroundCheck.run()
                        Futures.immediateFailedFuture<MediaItemsWithStartPosition>(
                            UnsupportedOperationException("Nothing to resume"),
                        )
                    } else {
                        player.shuffleModeEnabled = saved.shuffle
                        player.repeatMode = saved.repeatMode
                        Futures.immediateFuture(saved.items)
                    }
                },
                ContextCompat.getMainExecutor(this@PlaybackService),
            )
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (restoring) return
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_REPEAT_MODE_CHANGED,
                )
            ) {
                queue.save(player, includeQueue = events.contains(Player.EVENT_TIMELINE_CHANGED))
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            // Shuffle turned on mid-queue: the current item first, then everything else.
            if (shuffleModeEnabled) {
                player.setShuffleOrder(
                    StartFirstShuffleOrder.create(player.mediaItemCount, player.currentMediaItemIndex),
                )
            }
        }

        // Handled here and not in the UI, so it works with the app closed too. Deferred: the
        // session sends controllers one state update per message, and skipping right away would
        // clear the error before the app could tell the user.
        override fun onPlayerError(error: PlaybackException) {
            if (isUnplayableFile(error.errorCode)) {
                handler.removeCallbacks(skipBroken)
                handler.postDelayed(skipBroken, SKIP_BROKEN_DELAY_MS)
            }
        }
    }

    /** Drops the current (missing or corrupt) item and continues with the next one. */
    private val skipBroken = Runnable {
        if (player.playerError == null) return@Runnable // the user already moved on
        val broken = player.currentMediaItemIndex
        if (broken !in 0 until player.mediaItemCount) return@Runnable
        val resume = player.playWhenReady
        val next = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET && it != broken }
        player.removeMediaItem(broken)
        if (player.mediaItemCount == 0) return@Runnable
        if (next != null) {
            player.seekToDefaultPosition(if (next > broken) next - 1 else next)
            player.playWhenReady = resume
        } else {
            // It was the last one: back to the start of the queue, paused.
            player.seekToDefaultPosition(player.currentTimeline.getFirstWindowIndex(player.shuffleModeEnabled))
            player.playWhenReady = false
        }
        player.prepare()
    }

    /** A media-button start that did not lead to playback: satisfy the foreground start, then stop. */
    private val foregroundCheck = Runnable {
        if (foregroundServiceType == ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE) {
            stopSelfSafely(stop = !player.playWhenReady)
        }
    }

    /** Like Media3's private stopSelfSafely: a brief foreground start fulfils startForegroundService. */
    private fun stopSelfSafely(stop: Boolean) {
        try {
            ServiceCompat.startForeground(
                this, SHUTDOWN_NOTIFICATION_ID, shutdownNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: it was not a foreground start after all.
            Log.w(TAG, "foreground start not allowed", e)
        }
        if (stop) stopSelf()
    }

    private fun shutdownNotification(): Notification {
        val channelId = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(channelId, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(DefaultMediaNotificationProvider.DEFAULT_CHANNEL_NAME_RESOURCE_ID))
                .build(),
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_music)
            .setContentTitle(getString(R.string.app_name))
            .setSilent(true)
            .build()
    }

    private companion object {
        const val TAG = "PlaybackService"
        const val SHUTDOWN_NOTIFICATION_ID = 2001
        /** Well within the system's 10 s limit for calling startForeground. */
        const val FOREGROUND_CHECK_MS = 3_000L
        const val SKIP_BROKEN_DELAY_MS = 100L
    }
}
