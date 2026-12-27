package com.rahul.pustak.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import com.rahul.pustak.MainActivity

class TtsPlaybackService : Service() {

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val host = TtsAudioHost.getInstance(applicationContext)
        MediaButtonReceiver.handleIntent(host.mediaSession, intent)

        when (intent?.action) {
            ACTION_STOP -> {
                host.stopFromService()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PLAY_PAUSE -> host.togglePlayPause()
            ACTION_PREV -> host.skipPrevChunk()
            ACTION_NEXT -> host.skipNextChunk()
        }

        val state = host.state.value
        if (!state.isActive) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(host)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val host = TtsAudioHost.getInstance(applicationContext)
        if (!host.state.value.isPlaying) {
            host.stopFromService()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Book Audio Playback",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Controls for reading books aloud in the background"
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(host: TtsAudioHost): Notification {
        val state = host.state.value
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevIntent = actionPendingIntent(ACTION_PREV, 1)
        val playPauseIntent = actionPendingIntent(ACTION_PLAY_PAUSE, 2)
        val nextIntent = actionPendingIntent(ACTION_NEXT, 3)
        val stopIntent = actionPendingIntent(ACTION_STOP, 4)

        val subtitle = buildString {
            if (host.currentSubtitle.isNotBlank()) append(host.currentSubtitle)
            if (state.totalChunks > 0) {
                if (isNotEmpty()) append(" • ")
                append("Sentence ${(state.currentChunkIndex + 1).coerceAtMost(state.totalChunks)}/${state.totalChunks}")
            }
            if (!state.statusNote.isNullOrBlank()) {
                if (isNotEmpty()) append(" • ")
                append(state.statusNote)
            }
        }.ifBlank { "Reading aloud (${state.speechRate}x)" }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(host.currentTitle.ifBlank { "Pustak Audio" })
            .setContentText(subtitle)
            .setContentIntent(openAppIntent)
            .setDeleteIntent(stopIntent)
            .setOngoing(state.isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevIntent)
            .addAction(
                if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (state.isPlaying) "Pause" else "Play",
                playPauseIntent
            )
            .addAction(android.R.drawable.ic_media_next, "Next", nextIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setStyle(
                MediaStyle()
                    .setMediaSession(host.mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, TtsPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        private const val CHANNEL_ID = "pustak_tts_playback"
        private const val NOTIFICATION_ID = 1042

        const val ACTION_SYNC = "com.rahul.pustak.tts.SYNC"
        const val ACTION_PLAY_PAUSE = "com.rahul.pustak.tts.PLAY_PAUSE"
        const val ACTION_PREV = "com.rahul.pustak.tts.PREV"
        const val ACTION_NEXT = "com.rahul.pustak.tts.NEXT"
        const val ACTION_STOP = "com.rahul.pustak.tts.STOP"

        fun sync(context: Context) {
            val intent = Intent(context, TtsPlaybackService::class.java).setAction(ACTION_SYNC)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, TtsPlaybackService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }
}
