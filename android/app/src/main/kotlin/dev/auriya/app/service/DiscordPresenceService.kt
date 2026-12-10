package dev.auriya.app.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.auriya.app.MainActivity
import dev.auriya.app.R
import dev.auriya.app.discord.DiscordActivityPayload
import dev.auriya.app.discord.DiscordAssetResolver
import dev.auriya.app.discord.DiscordAuthManager
import dev.auriya.app.discord.DiscordConnectionStatus
import dev.auriya.app.discord.DiscordGatewaySession
import dev.auriya.app.discord.DiscordRuntimeStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Singleton state holder exposing live Discord RPC status to Settings without service binding.
 */
object DiscordPresenceCoordinator {
    private val _runtime = MutableStateFlow(DiscordRuntimeStatus())
    val runtime: StateFlow<DiscordRuntimeStatus> = _runtime.asStateFlow()

    internal fun publishRuntime(status: DiscordRuntimeStatus) {
        _runtime.value = status
    }
}

/**
 * Foreground service active only during whitelisted game sessions (or explicit UI test preview).
 */
class DiscordPresenceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var auth: DiscordAuthManager
    private lateinit var gateway: DiscordGatewaySession

    private var exitDebounceJob: Job? = null
    private var assetResolveJob: Job? = null
    private var collectJob: Job? = null
    @Volatile private var sessionGeneration = 0L
    @Volatile private var activeTrackPkg: String? = null
    @Volatile private var activeTrackLabel: String? = null
    @Volatile private var activeTrackMode: String? = null
    @Volatile private var activeTrackStartMs: Long = 0L

    private fun flushLastGameSession() {
        val pkg = activeTrackPkg ?: return
        val label = activeTrackLabel ?: return
        val mode = activeTrackMode ?: "Performance"
        val start = activeTrackStartMs
        if (start <= 0L) return
        val elapsedSec = ((System.currentTimeMillis() - start).coerceAtLeast(0L)) / 1_000L
        auth.recordLastGameSession(pkg, label, mode, elapsedSec)
        activeTrackPkg = null
        activeTrackLabel = null
        activeTrackMode = null
        activeTrackStartMs = 0L
    }

    override fun onCreate() {
        super.onCreate()
        auth = DiscordAuthManager.getInstance(this)
        gateway = DiscordGatewaySession(this, auth)
        createNotificationChannel()
        collectJob =
            scope.launch {
                gateway.runtime.collect { status ->
                    DiscordPresenceCoordinator.publishRuntime(status)
                }
            }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        when (action) {
            ACTION_START_GAME, ACTION_TEST_PREVIEW -> {
                val pkg = intent.getStringExtra(EXTRA_PKG) ?: packageName
                val mode = intent.getStringExtra(EXTRA_MODE) ?: "Performance"
                val explicitLabel = intent.getStringExtra(EXTRA_LABEL)
                val gameLabel = explicitLabel ?: resolveGameLabel(pkg)

                promoteForeground(gameLabel, mode)
                exitDebounceJob?.cancel()
                exitDebounceJob = null
                assetResolveJob?.cancel()
                val myGen = ++sessionGeneration

                scope.launch {
                    val clientId = auth.currentClientId()
                    val prefs = auth.currentPrefs()
                    if (clientId.isBlank() || (!prefs.enabled && action != ACTION_TEST_PREVIEW)) {
                        gateway.clearAndDisconnect()
                        stopForegroundAndSelf()
                        return@launch
                    }

                    val startedAt = System.currentTimeMillis()
                    if (action == ACTION_START_GAME) {
                        flushLastGameSession()
                        activeTrackPkg = pkg
                        activeTrackLabel = gameLabel
                        activeTrackMode = mode
                        activeTrackStartMs = startedAt
                        auth.recordLastGameSession(pkg, gameLabel, mode, 0L)
                    }
                    val cachedAsset = DiscordAssetResolver.getCachedAsset(clientId, pkg)
                    gateway.updateRuntimeInfo(
                        DiscordRuntimeStatus(
                            connection = DiscordConnectionStatus.CONNECTING,
                            activePackage = pkg,
                            activeGameName = gameLabel,
                            activeMode = mode,
                            startedAtMs = startedAt,
                            fgsBlockedWarning = auth.isFgsBlockedWarning(),
                        ),
                    )
                    val activity =
                        DiscordActivityPayload.fromGameSession(
                            applicationId = clientId,
                            gameName = gameLabel,
                            mode = mode,
                            startedAtMs = startedAt,
                            prefs = prefs,
                            largeImage = cachedAsset,
                        )
                    gateway.publishActivity(activity)

                    if (cachedAsset == null && myGen == sessionGeneration) {
                        assetResolveJob =
                            scope.launch {
                                val token = auth.accessToken() ?: return@launch
                                val resolved = DiscordAssetResolver.resolveGameAsset(pkg, clientId, token) ?: return@launch
                                if (myGen == sessionGeneration) {
                                    gateway.publishActivity(activity.copy(largeImage = resolved, largeText = gameLabel))
                                }
                            }
                    }
                }
            }

            ACTION_EXIT_GAME -> {
                exitDebounceJob?.cancel()
                exitDebounceJob =
                    scope.launch {
                        // Brief grace window prevents Gateway churn when swapping games rapidly.
                        delay(EXIT_GRACE_MS)
                        flushLastGameSession()
                        sessionGeneration++
                        assetResolveJob?.cancel()
                        gateway.clearAndDisconnect()
                        stopForegroundAndSelf()
                    }
            }

            ACTION_STOP_NOW -> {
                exitDebounceJob?.cancel()
                exitDebounceJob = null
                flushLastGameSession()
                sessionGeneration++
                assetResolveJob?.cancel()
                scope.launch {
                    gateway.clearAndDisconnect()
                    stopForegroundAndSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        flushLastGameSession()
        sessionGeneration++
        assetResolveJob?.cancel()
        exitDebounceJob?.cancel()
        collectJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promoteForeground(
        gameName: String,
        mode: String,
    ) {
        val notification = buildNotification(gameName, mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(
        gameName: String,
        mode: String,
    ): Notification {
        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.discord_notif_title, gameName))
            .setContentText(getString(R.string.discord_notif_body, mode))
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun resolveGameLabel(pkg: String): String =
        runCatching {
            val info = packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            packageManager.getApplicationLabel(info).toString()
        }.getOrElse {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
        }

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.discord_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.discord_channel_desc)
                setShowBadge(false)
            }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "auriya_discord_rpc"
        private const val NOTIFICATION_ID = 1004
        private const val EXIT_GRACE_MS = 2_000L

        const val ACTION_START_GAME = "dev.auriya.app.discord.START_GAME"
        const val ACTION_EXIT_GAME = "dev.auriya.app.discord.EXIT_GAME"
        const val ACTION_TEST_PREVIEW = "dev.auriya.app.discord.TEST_PREVIEW"
        const val ACTION_STOP_NOW = "dev.auriya.app.discord.STOP_NOW"

        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_LABEL = "label"
        private const val TEST_PREVIEW_PKG = "com.mobile.legends"

        fun startForGame(
            context: Context,
            pkg: String,
            mode: String,
        ) {
            val auth = DiscordAuthManager.getInstance(context)
            val intent =
                Intent(context, DiscordPresenceService::class.java).apply {
                    action = ACTION_START_GAME
                    putExtra(EXTRA_PKG, pkg)
                    putExtra(EXTRA_MODE, mode)
                }
            launchForegroundSafe(context, auth, intent)
        }

        fun scheduleExit(context: Context) {
            try {
                val intent =
                    Intent(context, DiscordPresenceService::class.java).apply {
                        action = ACTION_EXIT_GAME
                    }
                context.startService(intent)
            } catch (_: Throwable) {
            }
        }

        fun startTestPreview(
            context: Context,
            gameLabel: String,
            mode: String = "Performance",
        ) {
            val auth = DiscordAuthManager.getInstance(context)
            val intent =
                Intent(context, DiscordPresenceService::class.java).apply {
                    action = ACTION_TEST_PREVIEW
                    putExtra(EXTRA_PKG, TEST_PREVIEW_PKG)
                    putExtra(EXTRA_MODE, mode)
                    putExtra(EXTRA_LABEL, gameLabel)
                }
            launchForegroundSafe(context, auth, intent)
        }

        fun stopNow(context: Context) {
            runCatching {
                val intent =
                    Intent(context, DiscordPresenceService::class.java).apply {
                        action = ACTION_STOP_NOW
                    }
                context.startService(intent)
            }.onFailure {
                context.stopService(Intent(context, DiscordPresenceService::class.java))
            }
        }

        private fun launchForegroundSafe(
            context: Context,
            auth: DiscordAuthManager,
            intent: Intent,
        ) {
            try {
                context.startForegroundService(intent)
                if (auth.isFgsBlockedWarning()) auth.setFgsBlockedWarning(false)
            } catch (e: ForegroundServiceStartNotAllowedException) {
                android.util.Log.w("DiscordPresence", "Background FGS blocked by battery limits: ${e.message}")
                auth.setFgsBlockedWarning(true)
            } catch (t: Throwable) {
                android.util.Log.w("DiscordPresence", "Failed to start foreground presence service", t)
            }
        }
    }
}
