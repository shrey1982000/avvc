package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Foreground service required on Android 14+ (API 34+) before a
 * MediaProjection screen-capture session can be started.
 *
 * The service must be running — and must be declared with
 * android:foregroundServiceType="mediaProjection" in the manifest —
 * BEFORE ScreenCapturerAndroid.startCapture() is called.
 *
 * Lifecycle:
 *   Start  → MainActivity.startScreenShare() calls startForegroundService(intent)
 *   Stop   → MediaManager.stopScreenShare() calls stopScreenShareService(context)
 *             or the system stops MediaProjection (onStop callback) which
 *             also calls stopScreenShare() → stopSelf().
 */
class ScreenShareService : Service() {

    companion object {
        private const val CHANNEL_ID   = "screen_share_channel"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ScreenShareService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Nothing extra needed — just stay alive while screen share is active.
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
    }

    // ── Notification boilerplate ───────────────────────────────────────────

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screen Share",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Active while screen sharing is in progress"
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Screen sharing active")
            .setContentText("Tap to return to the call")
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .setSilent(true)
            .build()
}