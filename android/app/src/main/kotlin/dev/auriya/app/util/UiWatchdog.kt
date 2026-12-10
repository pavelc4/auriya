package dev.auriya.app.util

import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import dev.auriya.app.data.UiDropboxStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground-only watchdog detecting Main Looper stalls longer than [stallThresholdMs]
 * and saving cross-thread stack snapshots to [UiDropboxStore].
 */
class UiWatchdog(
    private val store: UiDropboxStore,
    private val checkIntervalMs: Long = 2_000L,
    private val stallThresholdMs: Long = 4_000L,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var stopLatch: CountDownLatch? = null

    fun startWhenForeground() {
        if (!running.compareAndSet(false, true)) return
        val latch = CountDownLatch(1)
        stopLatch = latch
        workerThread =
            Thread(
                {
                    runLoop(latch)
                },
                "auriya-ui-watchdog",
            ).apply {
                isDaemon = true
                start()
            }
    }

    fun stopWhenBackground() {
        if (!running.compareAndSet(true, false)) return
        stopLatch?.countDown()
        workerThread = null
        stopLatch = null
    }

    private fun runLoop(stopSignal: CountDownLatch) {
        val pendingPing = AtomicBoolean(false)
        while (running.get()) {
            if (stopSignal.await(checkIntervalMs, TimeUnit.MILLISECONDS)) {
                break
            }
            if (!running.get()) break

            pendingPing.set(true)
            mainHandler.post { pendingPing.set(false) }

            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(stallThresholdMs)
            while (running.get() && pendingPing.get()) {
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (remainingMs <= 0L) break
                if (stopSignal.await(remainingMs.coerceAtMost(250L), TimeUnit.MILLISECONDS)) {
                    return
                }
            }

            if (running.get() && pendingPing.get() && !Debug.isDebuggerConnected()) {
                val snapshot = captureMainThreadDump(stallThresholdMs)
                store.emit(
                    tag = "UI_STALL",
                    body = snapshot,
                    cooldownKey = "ui_stall",
                    cooldownMs = 30_000L,
                )
            }
        }
    }

    companion object {
        fun create(context: Context): UiWatchdog = UiWatchdog(UiDropboxStore.forApp(context))

        private fun captureMainThreadDump(thresholdMs: Long): String =
            buildString {
                val mainThread = Looper.getMainLooper().thread
                appendLine("Tag: UI_STALL")
                appendLine("ThresholdMs: $thresholdMs")
                appendLine("MainThread: ${mainThread.name} state=${mainThread.state}")
                appendLine("\n-- Main Thread Stack --")
                mainThread.stackTrace.forEach { frame ->
                    appendLine("  at $frame")
                }

                val otherThreads =
                    Thread
                        .getAllStackTraces()
                        .entries
                        .filter { (t, _) -> t != mainThread && t.state != Thread.State.WAITING }
                        .take(8)
                if (otherThreads.isNotEmpty()) {
                    appendLine("\n-- Other Active Threads --")
                    otherThreads.forEach { (thread, trace) ->
                        appendLine("${thread.name} (${thread.state}):")
                        trace.take(12).forEach { frame ->
                            appendLine("  at $frame")
                        }
                    }
                }
            }
    }
}
