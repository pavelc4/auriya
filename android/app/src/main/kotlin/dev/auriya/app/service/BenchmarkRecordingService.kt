package dev.auriya.app.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.auriya.app.MainActivity
import dev.auriya.app.R
import dev.auriya.app.discord.DiscordAuthManager

class BenchmarkRecordingService : Service() {
    companion object {
        const val CHANNEL_ID = "auriya_benchmark_channel"
        const val NOTIFICATION_ID = 1002

        fun start(
            context: Context,
            gameTitle: String,
        ) {
            try {
                val intent =
                    Intent(context, BenchmarkRecordingService::class.java).apply {
                        putExtra("game_title", gameTitle)
                    }
                context.startForegroundService(intent)
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w("BenchmarkRecording", "Background FGS blocked by battery limits: ${e.message}")
                DiscordAuthManager.getInstance(context).setFgsBlockedWarning(true)
            } catch (t: Throwable) {
                Log.w("BenchmarkRecording", "Failed to start benchmark foreground service", t)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, BenchmarkRecordingService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val gameTitle = intent?.getStringExtra("game_title") ?: "Game"
        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        val notification =
            NotificationCompat
                .Builder(this, CHANNEL_ID)
                .setContentTitle("Auriya Benchmark Active")
                .setContentText("Tracking frame telemetry for $gameTitle")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_benchmark_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.channel_benchmark_desc)
            }
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(channel)
    }
}
