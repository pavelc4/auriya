package dev.auriya.app.service

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.auriya.app.MainActivity
import dev.auriya.app.R
import dev.auriya.app.data.OverlayConfigSnapshot
import dev.auriya.app.data.OverlayPrefs
import dev.auriya.app.data.stats.Stats
import dev.auriya.app.data.stats.StatsParser
import dev.auriya.app.ui.overlay.components.CpuClusterInfo
import dev.auriya.app.ui.overlay.components.CpuCoreInfo
import dev.auriya.app.ui.overlay.components.OverlayHud
import dev.auriya.app.ui.overlay.components.OverlayTelemetry
import dev.auriya.app.ui.theme.AuriyaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private object CpuStatReader {
    private var prevTotal = 0L
    private var prevIdle = 0L
    private val prevCoreTotals = mutableMapOf<Int, Long>()
    private val prevCoreIdles = mutableMapOf<Int, Long>()

    data class CpuLoadResult(
        val totalLoadPct: Float,
        val coreLoads: Map<Int, Float>,
    )

    private fun parseNumbers(
        line: String,
        startOffset: Int,
    ): LongArray {
        val result = LongArray(10)
        var count = 0
        var current = 0L
        var inNum = false
        for (i in startOffset until line.length) {
            val c = line[i]
            if (c in '0'..'9') {
                current = current * 10L + (c - '0')
                inNum = true
            } else if (inNum) {
                if (count < 10) result[count++] = current
                current = 0L
                inNum = false
            }
        }
        if (inNum && count < 10) result[count++] = current
        return result
    }

    fun readCpuLoads(): CpuLoadResult {
        var totalLoad = 0f
        val coreLoads = mutableMapOf<Int, Float>()

        try {
            val file = java.io.File("/proc/stat")
            if (!file.canRead()) return CpuLoadResult(0f, emptyMap())

            file.useLines { lines ->
                for (line in lines) {
                    if (line.startsWith("cpu ")) {
                        val nums = parseNumbers(line, 4)
                        val total = nums.sum()
                        val idle = nums.getOrElse(3) { 0L } + nums.getOrElse(4) { 0L }
                        if (prevTotal > 0L) {
                            val dTotal = total - prevTotal
                            val dIdle = idle - prevIdle
                            if (dTotal > 0L) {
                                totalLoad = (100f * (dTotal - dIdle).coerceAtLeast(0L) / dTotal.toFloat()).coerceIn(0f, 100f)
                            }
                        }
                        prevTotal = total
                        prevIdle = idle
                    } else if (line.startsWith("cpu")) {
                        val spaceIdx = line.indexOf(' ')
                        if (spaceIdx > 3) {
                            val coreIdStr = line.substring(3, spaceIdx)
                            val coreId = coreIdStr.toIntOrNull()
                            if (coreId != null) {
                                val nums = parseNumbers(line, spaceIdx + 1)
                                val total = nums.sum()
                                val idle = nums.getOrElse(3) { 0L } + nums.getOrElse(4) { 0L }
                                val pTotal = prevCoreTotals[coreId] ?: 0L
                                val pIdle = prevCoreIdles[coreId] ?: 0L
                                if (pTotal > 0L) {
                                    val dTotal = total - pTotal
                                    val dIdle = idle - pIdle
                                    if (dTotal > 0L) {
                                        val pct = (100f * (dTotal - dIdle).coerceAtLeast(0L) / dTotal.toFloat()).coerceIn(0f, 100f)
                                        coreLoads[coreId] = pct
                                    }
                                }
                                prevCoreTotals[coreId] = total
                                prevCoreIdles[coreId] = idle
                            }
                        }
                    } else if (!line.startsWith("cpu")) {
                        break
                    }
                }
            }
        } catch (_: Exception) {
            // ignore
        }

        return CpuLoadResult(totalLoad, coreLoads)
    }
}

class OverlayService :
    Service(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {
    private lateinit var wm: WindowManager
    private lateinit var prefs: OverlayPrefs
    private var overlayView: ComposeView? = null
    private var pollingJob: Job? = null
    private var params: WindowManager.LayoutParams? = null
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var isDisplayAttached = true
    private var activeIntervalMs = -1L

    @Volatile
    private var lastStats: Stats? = null

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private val telemetryFlow = MutableStateFlow(OverlayTelemetry())

    private val displayReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        isDisplayAttached = false
                        stopPolling()
                    }

                    Intent.ACTION_SCREEN_ON -> {
                        isDisplayAttached = true
                        startPolling(prefs.configFlow.value.updateIntervalMs)
                    }
                }
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = OverlayPrefs.getInstance(this)
        registerDisplayReceiver()

        serviceScope.launch {
            prefs.configFlow.collect { cfg ->
                updateTouchPassthrough(cfg.touchPassthrough)
                val cached = lastStats
                if (cached != null && cfg.hasEnabledMetrics()) {
                    val updated = withContext(Dispatchers.IO) { queryTelemetry(cached, cfg) }
                    if (updated != telemetryFlow.value) {
                        telemetryFlow.value = updated
                    }
                }
            }
        }

        serviceScope.launch {
            prefs.configFlow
                .map { it.updateIntervalMs.coerceIn(200L, 5000L) }
                .distinctUntilChanged()
                .collect { intervalMs ->
                    if (isDisplayAttached && overlayView != null) {
                        startPolling(intervalMs)
                    }
                }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        startAsForeground()
        if (overlayView == null) {
            createOverlay()
        }
        val intervalMs = prefs.configFlow.value.updateIntervalMs.coerceIn(200L, 5000L)
        if (pollingJob?.isActive != true || activeIntervalMs != intervalMs) {
            startPolling(intervalMs)
        }
        return START_STICKY
    }

    private fun registerDisplayReceiver() {
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
        registerReceiver(displayReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    }

    private fun startAsForeground() {
        val channelId = "auriya_overlay_channel"
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel =
            NotificationChannel(
                channelId,
                getString(R.string.channel_overlay_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.channel_overlay_desc)
                setShowBadge(false)
            }
        notificationManager.createNotificationChannel(channel)

        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        val notification =
            NotificationCompat
                .Builder(this, channelId)
                .setContentTitle("Auriya Telemetry HUD")
                .setContentText("Performance overlay is active")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOngoing(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1003, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1003, notification)
        }
    }

    private fun buildWindowFlags(passthrough: Boolean): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            if (passthrough) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0

    private fun updateTouchPassthrough(enabled: Boolean) {
        val lp = params ?: return
        val view = overlayView ?: return
        val nextFlags = buildWindowFlags(enabled)
        if (lp.flags != nextFlags) {
            lp.flags = nextFlags
            try {
                wm.updateViewLayout(view, lp)
            } catch (_: Throwable) {
            }
        }
    }

    private fun createOverlay() {
        overlayView =
            ComposeView(this).apply {
                setViewTreeLifecycleOwner(this@OverlayService)
                setViewTreeSavedStateRegistryOwner(this@OverlayService)
                setViewTreeViewModelStoreOwner(this@OverlayService)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
                setContent {
                    AuriyaTheme(prefs = null) {
                        val config by prefs.configFlow.collectAsStateWithLifecycle()
                        if (config.hasEnabledMetrics()) {
                            val telemetry by telemetryFlow.collectAsStateWithLifecycle()

                            val dragModifier =
                                if (config.touchPassthrough) {
                                    Modifier
                                } else {
                                    Modifier.pointerInput(Unit) {
                                        var accX = 0f
                                        var accY = 0f
                                        var screenW = 0
                                        var screenH = 0

                                        detectDragGestures(
                                            onDragStart = {
                                                val lp = params ?: return@detectDragGestures
                                                val dm = resources.displayMetrics
                                                screenW = dm.widthPixels
                                                screenH = dm.heightPixels
                                                accX = lp.x.toFloat()
                                                accY = lp.y.toFloat()
                                            },
                                            onDragEnd = {
                                                val lp = params ?: return@detectDragGestures
                                                prefs.overlayX = lp.x
                                                prefs.overlayY = lp.y
                                            },
                                        ) { change, dragAmount ->
                                            change.consume()
                                            val lp = params ?: return@detectDragGestures
                                            accX += dragAmount.x
                                            accY += dragAmount.y
                                            val viewW = overlayView?.width ?: 0
                                            val viewH = overlayView?.height ?: 0
                                            val maxX = (screenW - viewW).coerceAtLeast(0)
                                            val maxY = (screenH - viewH).coerceAtLeast(0)

                                            val newX = accX.roundToInt().coerceIn(0, maxX)
                                            val newY = accY.roundToInt().coerceIn(0, maxY)

                                            if (newX != lp.x || newY != lp.y) {
                                                lp.x = newX
                                                lp.y = newY
                                                overlayView?.let {
                                                    try {
                                                        wm.updateViewLayout(it, lp)
                                                    } catch (_: Throwable) {
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                            OverlayHud(
                                telemetry = telemetry,
                                showFps = config.showFps,
                                showCpu = config.showCpu,
                                showGpu = config.showGpu,
                                showRam = config.showRam,
                                showTemp = config.showTemp,
                                showBattery = config.showBattery,
                                textSizeSp = config.textSizeSp,
                                bgOpacity = config.bgOpacity,
                                paddingDp = config.paddingDp,
                                cornerRadiusDp = config.cornerRadiusDp,
                                overlayMode = config.overlayMode,
                                modifier = dragModifier,
                            )
                        }
                    }
                }
            }

        val displayMetrics = resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels
        val screenHeight = displayMetrics.heightPixels

        val posX = prefs.overlayX.coerceIn(0, (screenWidth - 100).coerceAtLeast(0))
        val posY = prefs.overlayY.coerceIn(0, (screenHeight - 100).coerceAtLeast(0))

        params =
            WindowManager
                .LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    buildWindowFlags(prefs.touchPassthrough),
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = posX
                    y = posY
                }

        wm.addView(overlayView, params)
    }

    private fun startPolling(intervalMs: Long) {
        if (!isDisplayAttached) return
        val interval = intervalMs.coerceIn(200L, 5000L)
        activeIntervalMs = interval
        pollingJob?.cancel()
        pollingJob =
            serviceScope.launch(Dispatchers.IO) {
                while (isActive) {
                    val cfg = prefs.configFlow.value
                    if (!cfg.hasEnabledMetrics()) {
                        delay(1500L)
                        continue
                    }
                    try {
                        StatsParser.streamStats(interval).collect { stats ->
                            lastStats = stats
                            val currentCfg = prefs.configFlow.value
                            val data = queryTelemetry(stats, currentCfg)
                            if (data != telemetryFlow.value) {
                                telemetryFlow.value = data
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        delay(800L)
                    }
                }
            }
    }

    private fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
        activeIntervalMs = -1L
    }

    private fun queryTelemetry(
        stats: Stats?,
        config: OverlayConfigSnapshot,
    ): OverlayTelemetry {
        // 1. FPS
        var fpsVal = "--"
        var rawFpsNum = 0f
        if (config.showFps) {
            if (stats?.fps != null && stats.fps.avg > 0) {
                fpsVal = dev.auriya.app.data.AppPrefs.formatFps(stats.fps.avg, config.roundFps)
                rawFpsNum = stats.fps.avg.toFloat()
            } else {
                fpsVal = "0"
            }
        }

        // 2. CPU Clusters & Load (samples at the exact chosen stream interval)
        val cpuClusters = mutableListOf<String>()
        val cpuClusterLabels = mutableListOf<String>()
        val cpuClusterList = mutableListOf<CpuClusterInfo>()
        val cpuCoreList = mutableListOf<CpuCoreInfo>()
        var maxFreqKHz = 0L
        var cpuLoadPct = 0f

        if (config.showCpu) {
            val needProcStat =
                (stats?.cpu?.load_pct == null || stats.cpu.load_pct <= 0f) ||
                    (config.cpuStyle == "cores" && stats.cpu.cores.any { it.load_pct <= 0f })
            val procStat = if (needProcStat) CpuStatReader.readCpuLoads() else null
            cpuLoadPct =
                if (stats?.cpu?.load_pct != null && stats.cpu.load_pct > 0f) {
                    stats.cpu.load_pct
                } else {
                    procStat?.totalLoadPct ?: 0f
                }

            stats?.cpu?.cores?.let { cores ->
                val clustersMap = mutableMapOf<Int, MutableList<Long>>()
                val clusterLoadsMap = mutableMapOf<Int, MutableList<Float>>()
                val clusterNameMap = mutableMapOf<Int, String>()
                val clusterLabelMap = mutableMapOf<Int, String>()
                val hasPrime = cores.any { it.cluster.equals("prime", ignoreCase = true) }

                cores.forEach { core ->
                    val mhz = core.khz / 1000L
                    val coreLoad = if (core.load_pct > 0f) core.load_pct else (procStat?.coreLoads?.get(core.id) ?: cpuLoadPct)
                    cpuCoreList.add(CpuCoreInfo(core.id, mhz, coreLoad))

                    val (clusterId, name, label) =
                        when (core.cluster.lowercase().trim()) {
                            "little", "0" -> Triple(0, "little", "L")
                            "big", "mid", "1" -> Triple(1, "big", if (hasPrime) "M" else "B")
                            "prime", "2" -> Triple(2, "prime", "P")
                            else -> Triple(core.cluster.toIntOrNull() ?: 0, "cpu${core.cluster}", "C${core.cluster}")
                        }
                    if (core.khz > 0) {
                        clustersMap.getOrPut(clusterId) { mutableListOf() }.add(core.khz)
                        clusterLoadsMap.getOrPut(clusterId) { mutableListOf() }.add(coreLoad)
                        clusterNameMap[clusterId] = name
                        clusterLabelMap[clusterId] = label
                        if (core.khz > maxFreqKHz) maxFreqKHz = core.khz
                    }
                }
                clustersMap.keys.sorted().forEach { cId ->
                    val freqs = clustersMap[cId]!!
                    val avgFreqKHz = freqs.average()
                    val freqGHz = avgFreqKHz / 1_000_000.0
                    val avgLoad = clusterLoadsMap[cId]?.average()?.toFloat() ?: cpuLoadPct
                    val avgMhz = (avgFreqKHz / 1000.0).toLong()

                    cpuClusters.add("%.1f".format(freqGHz))
                    cpuClusterLabels.add(clusterLabelMap[cId] ?: "C")
                    cpuClusterList.add(CpuClusterInfo(clusterNameMap[cId] ?: "cluster", avgMhz, avgLoad))
                }
            }
        }
        val maxCpuFreqGHz = if (maxFreqKHz > 0) maxFreqKHz / 1_000_000f else 0f

        // 3. GPU
        var gpuFreqVal = "--"
        var gpuLoadVal = "--"
        var hasGpuDevice = false
        if (config.showGpu) {
            stats?.gpu?.let { gpu ->
                if (gpu.vendor != null && gpu.vendor != "None" && !gpu.vendor.contains("None")) {
                    hasGpuDevice = true
                }
                if (gpu.mhz != null && gpu.mhz > 0) {
                    gpuFreqVal = "${gpu.mhz}M"
                    hasGpuDevice = true
                }
                if (gpu.load_pct != null) {
                    gpuLoadVal = "${gpu.load_pct}%"
                }
            }
        }

        // 4. CPU Temp
        var cpuTempVal = "--"
        var rawCpuTempNum = 0f
        if (config.showTemp) {
            stats?.thermal?.cpu_c?.let { temp ->
                if (temp > 0f) {
                    cpuTempVal = "%.0f°C".format(temp)
                    rawCpuTempNum = temp
                }
            }
        }

        // 5. Battery Temp (IPC primary; BatteryManager fallback at same stream interval)
        var batTempVal = "--"
        var rawBatTempNum = 0f
        if (config.showBattery) {
            val ipcBatTemp = stats?.thermal?.battery_c
            if (ipcBatTemp != null && ipcBatTemp > 0f) {
                batTempVal = "%.0f°C".format(ipcBatTemp)
                rawBatTempNum = ipcBatTemp
            } else {
                try {
                    val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val raw = intent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
                    if (raw > 0) {
                        val c = raw / 10.0f
                        batTempVal = "%.0f°C".format(c)
                        rawBatTempNum = c
                    }
                } catch (_: Throwable) {
                }
            }
        }

        // 6. Memory (RAM, updated at the same stream interval)
        var ramVal = "--"
        if (config.showRam) {
            try {
                val actManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                actManager.getMemoryInfo(memInfo)
                val usedBytes = memInfo.totalMem - memInfo.availMem
                val usedGB = usedBytes / (1024.0 * 1024.0 * 1024.0)
                ramVal = "%.1fG".format(usedGB)
            } catch (_: Throwable) {
            }
        }

        val cpuText =
            if (config.showCpu && (cpuClusters.isNotEmpty() || cpuLoadPct > 0f)) {
                when (config.cpuStyle) {
                    "tags" ->
                        if (cpuClusterLabels.isNotEmpty()) {
                            cpuClusterLabels.zip(cpuClusters).joinToString(" · ") { (lbl, frq) -> "$lbl $frq" }
                        } else {
                            cpuClusters.joinToString(" ")
                        }

                    "overview", "load_peak" ->
                        if (maxCpuFreqGHz > 0f) {
                            "%.0f%% | %.1f GHz".format(cpuLoadPct, maxCpuFreqGHz)
                        } else {
                            "%.0f%%".format(cpuLoadPct)
                        }

                    else -> cpuClusters.joinToString(" · ")
                }
            } else {
                ""
            }

        val gpuText =
            if (config.showGpu && hasGpuDevice) {
                when {
                    gpuFreqVal != "--" && gpuLoadVal != "--" ->
                        if (config.isCompact) "$gpuLoadVal · $gpuFreqVal" else "$gpuLoadVal | $gpuFreqVal"

                    gpuLoadVal != "--" -> gpuLoadVal
                    gpuFreqVal != "--" -> gpuFreqVal
                    else -> ""
                }
            } else {
                ""
            }

        return OverlayTelemetry(
            fps = fpsVal,
            rawFps = rawFpsNum,
            cpuText = cpuText,
            cpuClusters = cpuClusters,
            cpuClusterLabels = cpuClusterLabels,
            cpuClusterList = cpuClusterList,
            cpuCoreList = cpuCoreList,
            cpuStyle = config.cpuStyle,
            cpuLoadPct = cpuLoadPct,
            maxCpuFreqGHz = maxCpuFreqGHz,
            gpuText = gpuText,
            ramText = if (config.showRam && ramVal != "--") ramVal else "",
            tempText = if (config.showTemp && cpuTempVal != "--") cpuTempVal else "",
            batText = if (config.showBattery && batTempVal != "--") batTempVal else "",
            rawCpuTemp = rawCpuTempNum,
            rawBatTemp = rawBatTempNum,
        )
    }

    override fun onDestroy() {
        isRunning = false
        stopPolling()
        try {
            unregisterReceiver(displayReceiver)
        } catch (_: Throwable) {
        }
        overlayView?.let {
            it.disposeComposition()
            try {
                wm.removeViewImmediate(it)
            } catch (_: Throwable) {
            }
        }
        overlayView = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java)
            try {
                context.startForegroundService(intent)
            } catch (_: Throwable) {
                dev.auriya.app.data.RootShell.run(
                    "am start-foreground-service -n ${context.packageName}/dev.auriya.app.service.OverlayService",
                )
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, OverlayService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
