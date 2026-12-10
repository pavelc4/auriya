package dev.auriya.app.discord

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * Manages the active Discord Gateway WebSocket lifecycle for active game sessions only.
 */
internal class DiscordGatewaySession(
    private val context: Context,
    private val auth: DiscordAuthManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val recentSendsMs = mutableListOf<Long>()

    private val _runtime = MutableStateFlow(DiscordRuntimeStatus())
    val runtime: StateFlow<DiscordRuntimeStatus> = _runtime.asStateFlow()

    @Volatile private var activeConnection: GatewayConnection? = null
    @Volatile private var desiredActivity: DiscordActivityPayload? = null
    @Volatile private var lastSentActivity: DiscordActivityPayload? = null
    @Volatile private var connectFailures = 0
    @Volatile private var reconnectJob: Job? = null
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun updateRuntimeInfo(status: DiscordRuntimeStatus) {
        _runtime.value = status
    }

    suspend fun publishActivity(activity: DiscordActivityPayload) {
        desiredActivity = activity
        val existing = lastSentActivity
        if (existing != null && activity.isEquivalentTo(existing) && activeConnection?.isReady == true) {
            return
        }
        sendOrReconnect(activity)
    }

    suspend fun clearAndDisconnect() {
        desiredActivity = null
        reconnectJob?.cancel()
        reconnectJob = null
        unregisterNetworkCallback()
        sessionMutex.withLock {
            lastSentActivity = null
            connectFailures = 0
            val conn = activeConnection
            activeConnection = null
            if (conn != null) {
                conn.sendPresence(null)
                conn.close(code = 1000)
            }
        }
        _runtime.value =
            DiscordRuntimeStatus(
                connection =
                    if (auth.shouldTriggerService()) {
                        DiscordConnectionStatus.IDLE
                    } else {
                        DiscordConnectionStatus.OFF
                    },
                fgsBlockedWarning = auth.isFgsBlockedWarning(),
            )
    }

    private suspend fun sendOrReconnect(activity: DiscordActivityPayload) {
        if (!hasValidatedNetwork()) {
            _runtime.value =
                _runtime.value.copy(
                    connection = DiscordConnectionStatus.OFFLINE_PAUSED,
                    errorDetail = null,
                )
            registerNetworkCallback()
            return
        }

        val conn =
            sessionMutex.withLock {
                activeConnection?.takeIf { it.isReady } ?: openFreshConnectionLocked()
            } ?: return

        val now = System.currentTimeMillis()
        if (!DiscordProtocolCodec.canSendNow(recentSendsMs, now)) {
            delay(1_200L)
        }
        if (conn.sendPresence(activity)) {
            recentSendsMs.add(System.currentTimeMillis())
            lastSentActivity = activity
            _runtime.value =
                _runtime.value.copy(
                    connection = DiscordConnectionStatus.LIVE,
                    errorDetail = null,
                )
        }
    }

    private suspend fun openFreshConnectionLocked(): GatewayConnection? {
        val token = auth.accessToken()
        if (token.isNullOrBlank()) {
            _runtime.value =
                _runtime.value.copy(
                    connection = DiscordConnectionStatus.AUTH_EXPIRED,
                    errorDetail = "Sign in to Discord again.",
                )
            return null
        }

        _runtime.value = _runtime.value.copy(connection = DiscordConnectionStatus.CONNECTING, errorDetail = null)
        var created: GatewayConnection? = null
        val fresh =
            GatewayConnection(token = token) { code ->
                created?.let { onConnectionClosed(it, code, token) }
            }
        created = fresh

        val ok = fresh.awaitReady()
        return if (ok) {
            activeConnection = fresh
            connectFailures = 0
            fresh
        } else {
            scheduleBackoffReconnect()
            null
        }
    }

    private fun onConnectionClosed(
        closed: GatewayConnection,
        code: Int,
        tokenUsed: String,
    ) {
        scope.launch {
            val wasActive =
                sessionMutex.withLock {
                    (activeConnection === closed).also { if (it) activeConnection = null }
                }
            if (!wasActive || desiredActivity == null) return@launch
            lastSentActivity = null
            if (code == CLOSE_AUTH_FAILED) {
                val renewed = auth.renewToken(tokenUsed)
                if (renewed == null) {
                    desiredActivity = null
                    _runtime.value =
                        _runtime.value.copy(
                            connection = DiscordConnectionStatus.AUTH_EXPIRED,
                            errorDetail = "Discord authorization expired.",
                        )
                    return@launch
                }
            }
            connectFailures++
            scheduleBackoffReconnect()
        }
    }

    private fun scheduleBackoffReconnect() {
        val activity = desiredActivity ?: return
        if (!hasValidatedNetwork()) {
            _runtime.value = _runtime.value.copy(connection = DiscordConnectionStatus.OFFLINE_PAUSED)
            registerNetworkCallback()
            return
        }
        val waitMs = BACKOFF_MS[(connectFailures - 1).coerceIn(0, BACKOFF_MS.lastIndex)]
        _runtime.value = _runtime.value.copy(connection = DiscordConnectionStatus.ERROR, errorDetail = "Retrying in ${waitMs / 1000}s")
        reconnectJob?.cancel()
        reconnectJob =
            scope.launch {
                delay(waitMs)
                val latest = desiredActivity ?: return@launch
                sendOrReconnect(latest)
            }
    }

    private fun hasValidatedNetwork(): Boolean =
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(true)

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val cb =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val activity = desiredActivity ?: return
                    scope.launch {
                        unregisterNetworkCallback()
                        connectFailures = 0
                        sendOrReconnect(activity)
                    }
                }
            }
        networkCallback = cb
        try {
            cm.registerDefaultNetworkCallback(cb)
        } catch (_: Throwable) {
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {
        }
    }

    private class GatewayConnection(
        private val token: String,
        private val onClosedCallback: (code: Int) -> Unit,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val ready = CompletableDeferred<Boolean>()
        private val readySucceeded = AtomicBoolean(false)
        private val closed = AtomicBoolean(false)

        @Volatile private var sequence: Long? = null
        @Volatile private var heartbeatAcked = true
        private var heartbeatJob: Job? = null

        private val client =
            DiscordWebSocketClient(
                url = GATEWAY_URL,
                onText = ::handleFrame,
                onClosed = { code, _ -> closeInternal(code) },
                onFailure = { ready.complete(false) },
            )

        val isReady: Boolean
            get() = readySucceeded.get() && !closed.get()

        suspend fun awaitReady(): Boolean {
            client.connectAsync()
            val ok = withTimeoutOrNull(READY_TIMEOUT_MS) { ready.await() } == true
            if (ok) {
                readySucceeded.set(true)
            } else {
                close(code = 4009)
            }
            return ok
        }

        fun sendPresence(activity: DiscordActivityPayload?): Boolean {
            if (!isReady) return false
            return client.sendText(DiscordProtocolCodec.buildPresenceFrame(activity))
        }

        fun close(code: Int = 1000) {
            if (!closed.compareAndSet(false, true)) return
            ready.complete(false)
            heartbeatJob?.cancel()
            client.close(code = code)
            scope.launch {
                onClosedCallback(code)
                scope.cancel()
            }
        }

        private fun handleFrame(raw: String) {
            val env = DiscordProtocolCodec.parseGatewayEnvelope(raw) ?: return
            if (env.sequence != null) {
                sequence = env.sequence
            }
            when (env.op) {
                10 -> {
                    val intervalMs = env.heartbeatIntervalMs ?: 41_250L
                    startHeartbeat(intervalMs)
                    client.sendText(DiscordProtocolCodec.buildIdentifyFrame(token))
                }
                11 -> heartbeatAcked = true
                1 -> sendHeartbeat()
                7, 9 -> close(code = 4000)
                0 -> {
                    if (env.eventName == "READY") {
                        ready.complete(true)
                    }
                }
            }
        }

        private fun startHeartbeat(intervalMs: Long) {
            heartbeatJob?.cancel()
            heartbeatJob =
                scope.launch {
                    delay((intervalMs * Random.nextDouble()).toLong())
                    while (isActive && !closed.get()) {
                        if (!heartbeatAcked) {
                            close(code = 4009)
                            return@launch
                        }
                        sendHeartbeat()
                        delay(intervalMs)
                    }
                }
        }

        private fun sendHeartbeat() {
            heartbeatAcked = false
            client.sendText(DiscordProtocolCodec.buildHeartbeatFrame(sequence))
        }

        private fun closeInternal(code: Int) {
            if (!closed.compareAndSet(false, true)) return
            ready.complete(false)
            heartbeatJob?.cancel()
            scope.launch {
                onClosedCallback(code)
                scope.cancel()
            }
        }
    }

    companion object {
        private const val GATEWAY_URL = "wss://gateway.discord.gg/?v=9&encoding=json"
        private const val READY_TIMEOUT_MS = 20_000L
        private const val CLOSE_AUTH_FAILED = 4004
        private val BACKOFF_MS = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L, 60_000L)
    }
}
