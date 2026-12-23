package ai.flare.android.voice

import ai.flare.android.FlareApp
import ai.flare.android.MainActivity
import ai.flare.android.R
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Transparent Android Foreground Service (`FOREGROUND_SERVICE_TYPE_MICROPHONE`) for
 * explicit user-initiated voice sessions.
 *
 * Guarantees:
 *  - Microphone usage is always visibly indicated by an ongoing system notification.
 *  - Includes a 1-tap "End Session" action directly in the notification shade.
 *  - Never starts silently on boot or in the background without user initiation.
 */
class VoiceSessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                sendBroadcast(Intent(BROADCAST_SESSION_ENDED).setPackage(packageName))
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val notification = buildNotification()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification() = NotificationCompat.Builder(this, FlareApp.VOICE_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_flare_launcher)
        .setContentTitle("Flare voice session active")
        .setContentText("Listening for your command — tap End Session anytime")
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .addAction(
            0,
            "End Session",
            PendingIntent.getService(
                this,
                1,
                Intent(this, VoiceSessionService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    companion object {
        const val NOTIFICATION_ID = 4101
        const val ACTION_START = "ai.flare.android.voice.ACTION_START"
        const val ACTION_STOP = "ai.flare.android.voice.ACTION_STOP"
        const val BROADCAST_SESSION_ENDED = "ai.flare.android.voice.SESSION_ENDED"

        fun start(context: Context) {
            val intent = Intent(context, VoiceSessionService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, VoiceSessionService::class.java).setAction(ACTION_STOP)
            try {
                context.startService(intent)
            } catch (_: Throwable) {
                // Service not running
            }
        }
    }
}
