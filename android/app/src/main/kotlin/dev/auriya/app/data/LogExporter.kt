package dev.auriya.app.data

import dev.auriya.shared.config.ConfigPaths
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPOutputStream
import kotlin.math.min

internal interface LogSource {
    fun listEntries(dirPath: String): List<RootFileEntry>

    fun exists(path: String): Boolean

    fun readBytes(
        path: String,
        maxBytes: Int = MAX_ENTRY_BYTES,
    ): ByteArray?

    fun runCommand(cmd: String): String?

    fun openOutputStream(path: String): OutputStream

    companion object {
        const val MAX_ENTRY_BYTES = 16 * 1024 * 1024
    }
}

private object RootLogSource : LogSource {
    override fun listEntries(dirPath: String): List<RootFileEntry> = RootShell.listEntries(dirPath)

    override fun exists(path: String): Boolean = RootShell.exists(path)

    override fun readBytes(
        path: String,
        maxBytes: Int,
    ): ByteArray? = RootShell.readBytes(path, maxBytes)

    override fun runCommand(cmd: String): String? =
        RootShell.runWithStderr(cmd).takeIf { it.isNotEmpty() }

    override fun openOutputStream(path: String): OutputStream = RootShell.openOutputStream(path)
}

/**
 * Sanitizes secrets, tokens, emails, and device identifiers before sharing logs publicly.
 */
internal object LogRedactor {
    private val BEARER_REGEX = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+")
    private val KV_SECRET_REGEX =
        Regex("(?i)\\b(access_token|refresh_token|token|secret|cookie|password|imei|serialno|ro\\.serialno|ro\\.boot\\.serialno)\\b([:=\\s]+)([^\\s,;\"'\\]]+)")
    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    fun redact(text: String): String {
        var out = BEARER_REGEX.replace(text, "Bearer [REDACTED]")
        out =
            KV_SECRET_REGEX.replace(out) { match ->
                "${match.groupValues[1]}${match.groupValues[2]}[REDACTED]"
            }
        out = EMAIL_REGEX.replace(out, "[REDACTED_EMAIL]")
        return out
    }
}

/**
 * Collects Auriya, KernelSU/KernelSU-Next, kernel, Android crash/system, and
 * hardware diagnostics directly via libsu file APIs and writes a POSIX ustar
 * gzipped archive to [ARCHIVE_PATH].
 */
object LogExporter {
    const val ARCHIVE_PATH: String = "/sdcard/Download/AuriyaLogs.tar.gz"
    private const val ARCHIVE_ROOT: String = "AuriyaLogs"

    private val KSU_LOG_REGEX = Regex("kernelsu|ksud|ksu", RegexOption.IGNORE_CASE)
    private val PROP_FILTER_REGEX =
        Regex(
            "ro\\.product|ro\\.board|ro\\.hardware|ro\\.soc|ro\\.build\\.version|" +
                "ro\\.gfx|vendor\\.hwc|debug\\.hwui|debug\\.renderengine",
            RegexOption.IGNORE_CASE,
        )
    private val WINDOW_FILTER_REGEX = Regex("mCurrentFocus|mFocusedApp|DisplayFrames")
    private val PLATFORM_GPU_REGEX = Regex("gpu|mali|sgpu|exynos|pvr|ged|fpsgo", RegexOption.IGNORE_CASE)

    fun export(uiDropboxDir: File? = null): Result<String> =
        exportTo(RootLogSource, ARCHIVE_PATH, uiDropboxDir)

    internal fun exportTo(
        source: LogSource,
        outputPath: String,
        uiDropboxDir: File? = null,
    ): Result<String> =
        runCatching {
            TarGzWriter(source.openOutputStream(outputPath)).use { writer ->
                collectManifest(writer, source)
                val hwDump = collectAuriya(writer, source, uiDropboxDir)
                val dmesg = collectKernel(writer, source)
                collectKernelSu(writer, source, dmesg)
                collectAndroidSystem(writer, source)
                collectHardwareMap(writer, source, hwDump)
            }
            outputPath
        }

    private fun collectManifest(
        writer: TarGzWriter,
        source: LogSource,
    ) {
        val timestampFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        val manifest =
            buildString {
                appendLine("exported_utc=${timestampFormat.format(Date())}")
                source.runCommand("uname -a")?.let { appendLine("uname=$it") }
                source.runCommand("id")?.let { appendLine("uid=$it") }
            }
        writer.addText("manifest.txt", manifest)
    }

    private fun collectAuriya(
        writer: TarGzWriter,
        source: LogSource,
        uiDropboxDir: File?,
    ): String? {
        source.readBytes("/data/adb/auriya/daemon.log")?.let { bytes ->
            writer.addBytes("auriya.log", bytes)
        }
        source
            .listEntries("/data/adb/auriya")
            .filter { !it.isDirectory && it.name.startsWith("daemon.log") }
            .forEach { copyFile(source, writer, it.path, "auriya/${it.name}") }

        copyFile(source, writer, "/data/adb/auriya/crash.log", "auriya/crash.log")
        copyFile(source, writer, "/data/adb/auriya/boot_error.log", "auriya/boot_error.log")
        copyFile(source, writer, "/data/adb/auriya/alive.marker", "auriya/alive.marker")
        copyFile(source, writer, "/data/adb/auriya/signal.marker", "auriya/signal.marker")
        copyRecentFiles(source, writer, "/data/adb/auriya/dropbox", "auriya/dropbox", limit = 10)
        copyLocalDirFiles(writer, uiDropboxDir, "auriya/ui_dropbox", limit = 10)

        copyFile(source, writer, ConfigPaths.SETTINGS_FILE, "auriya/settings.toml")
        copyFile(source, writer, ConfigPaths.GAMELIST_FILE, "auriya/gamelist.toml")
        copyFile(source, writer, "/data/adb/modules/auriya/module.prop", "auriya/module.prop")

        val ctl = ConfigPaths.AURIYACTL_BIN
        listOf(
            "info" to "auriya/auriyactl_info.txt",
            "status" to "auriya/auriyactl_status.txt",
            "get-pid" to "auriya/auriyactl_pid.txt",
            "doctor" to "auriya/auriyactl_doctor.txt",
            "binder probe" to "auriya/auriyactl_binder_probe.txt",
            "binder display" to "auriya/auriyactl_binder_display.txt",
            "binder thermal" to "auriya/auriyactl_binder_thermal.txt",
            "walt status" to "auriya/auriyactl_walt.txt",
            "fg" to "auriya/auriyactl_fg.txt",
            "thermal" to "auriya/auriyactl_thermal.txt",
        ).forEach { (subCmd, targetPath) ->
            source.runCommand("$ctl $subCmd")?.let { output ->
                writer.addText(targetPath, output)
            }
        }
        return source.runCommand("$ctl doctor --hw-dump")
    }

    private fun collectKernel(
        writer: TarGzWriter,
        source: LogSource,
    ): String {
        val dmesg = source.runCommand("dmesg").orEmpty()
        if (dmesg.isNotEmpty()) {
            writer.addText("kernel.log", dmesg)
        }
        copyFile(source, writer, "/proc/last_kmsg", "kernel/last_kmsg.log")
        copyFile(source, writer, "/proc/store_lastkmsg", "kernel/store_lastkmsg.log")
        copyFile(source, writer, "/proc/reset_reason", "kernel/reset_reason.txt")

        source
            .listEntries("/sys/fs/pstore")
            .filter { !it.isDirectory }
            .forEach { copyFile(source, writer, it.path, "kernel/pstore/${it.name}") }

        return dmesg
    }

    private fun collectKernelSu(
        writer: TarGzWriter,
        source: LogSource,
        dmesg: String,
    ) {
        copyRecentRedactedTextOrBinary(source, writer, "/data/adb/ksu/log", "kernelsu/logs", limit = 6)
        copyFile(source, writer, "/data/adb/ksu/preinit_status", "kernelsu/preinit_status")

        val ksuDmesg =
            dmesg
                .lineSequence()
                .filter { KSU_LOG_REGEX.containsMatchIn(it) }
                .joinToString("\n")
        if (ksuDmesg.isNotEmpty()) {
            writer.addText("kernelsu/ksu_dmesg.log", ksuDmesg)
        }

        val ksuInfo =
            buildString {
                val version =
                    listOf("/data/adb/ksu/bin/ksud", "/data/adb/ksud", "ksud")
                        .firstNotNullOfOrNull { bin -> source.runCommand("$bin --version") }
                appendLine("=== ksud version ===")
                appendLine(version ?: "(ksud not found)")

                appendLine("=== /data/adb/ksu ===")
                source.listEntries("/data/adb/ksu").forEach { entry ->
                    appendLine("${if (entry.isDirectory) "d" else "f"} ${entry.name}")
                }

                appendLine("=== /data/adb/modules ===")
                source
                    .listEntries("/data/adb/modules")
                    .filter { it.isDirectory }
                    .sortedBy { it.name }
                    .forEach { moduleDir ->
                        appendLine("module=${moduleDir.name}")
                        val disabled = source.exists("${moduleDir.path}/disable")
                        if (disabled) appendLine("[disabled]")
                        source.readBytes("${moduleDir.path}/module.prop")?.let { propBytes ->
                            appendLine(propBytes.toString(Charsets.UTF_8).trimEnd())
                        }
                        appendLine()
                    }
            }
        writer.addText("kernelsu/ksu_info.txt", ksuInfo)

        copyFile(source, writer, "/cache/magisk.log", "kernelsu/magisk.log")
        source
            .listEntries("/data/adb/ap/log")
            .filter { !it.isDirectory }
            .forEach { copyFile(source, writer, it.path, "kernelsu/apatch/${it.name}") }
    }

    private fun collectAndroidSystem(
        writer: TarGzWriter,
        source: LogSource,
    ) {
        source.runCommand("logcat -b system,events,crash -d -t 3000")?.let { output ->
            writer.addText("android/logcat_system_events_crash.log", LogRedactor.redact(output))
        }

        source.runCommand("service list")?.let { services ->
            writer.addText("android/service_list.txt", services)
        }

        copyRecentFiles(source, writer, "/data/tombstones", "android/tombstones", limit = 3)
        copyRecentFiles(source, writer, "/data/anr", "android/anr", limit = 3)
        copyRecentRedactedTextOrBinary(source, writer, "/data/system/dropbox", "android/dropbox", limit = 5)
        copyRecentFiles(source, writer, "/data/misc/logd", "android/logd_persist", limit = 3)

        val windowDisplays = source.runCommand("dumpsys window displays").orEmpty()
        val displayDump = source.runCommand("dumpsys display").orEmpty()
        if (windowDisplays.isNotEmpty() || displayDump.isNotEmpty()) {
            val summary =
                buildString {
                    appendLine("=== window displays ===")
                    windowDisplays
                        .lineSequence()
                        .filter { WINDOW_FILTER_REGEX.containsMatchIn(it) }
                        .forEach { appendLine(it) }
                    appendLine("=== display ===")
                    displayDump
                        .lineSequence()
                        .take(120)
                        .forEach { appendLine(it) }
                }
            writer.addText("android/dumpsys_window_display.txt", summary)
        }

        val devLogs =
            buildString {
                appendLine("=== /dev/log ===")
                source.listEntries("/dev/log").forEach { appendLine(it.name) }
                appendLine("=== /dev/socket/log* ===")
                source
                    .listEntries("/dev/socket")
                    .filter { it.name.startsWith("log") }
                    .forEach { appendLine(it.name) }
            }
        writer.addText("android/sockets_dev_log.txt", devLogs)
    }

    private fun collectHardwareMap(
        writer: TarGzWriter,
        source: LogSource,
        hwDumpFromDaemon: String?,
    ) {
        source.runCommand("getprop")?.let { props ->
            val filtered =
                props
                    .lineSequence()
                    .filter { PROP_FILTER_REGEX.containsMatchIn(it) }
                    .joinToString("\n")
            writer.addText("hardware/props.txt", filtered)
        }

        val sysfsMap =
            buildString {
                appendLine("=== device-tree & cpuinfo ===")
                readText(source, "/proc/device-tree/model")?.replace("\u0000", " ")?.let {
                    appendLine("dt_model=$it")
                }
                readText(source, "/proc/device-tree/compatible")?.replace("\u0000", " ")?.let {
                    appendLine("dt_compatible=$it")
                }
                readText(source, "/proc/cpuinfo")
                    ?.lineSequence()
                    ?.filter {
                        it.startsWith("Hardware") ||
                            it.startsWith("CPU implementer") ||
                            it.startsWith("CPU part")
                    }
                    ?.take(6)
                    ?.forEach { appendLine(it) }

                appendLine("=== cpufreq policies ===")
                source
                    .listEntries("/sys/devices/system/cpu/cpufreq")
                    .filter { it.name.startsWith("policy") }
                    .sortedBy { it.name }
                    .forEach { pol ->
                        val cpus = readText(source, "${pol.path}/related_cpus").orEmpty()
                        val drv = readText(source, "${pol.path}/scaling_driver").orEmpty()
                        val gov = readText(source, "${pol.path}/scaling_governor").orEmpty()
                        val govs = readText(source, "${pol.path}/scaling_available_governors").orEmpty()
                        val freqs = readText(source, "${pol.path}/scaling_available_frequencies").orEmpty()
                        appendLine("${pol.name}: cpus=[$cpus] driver=$drv gov=$gov avail=[$govs] freqs=[$freqs]")
                    }

                appendSection("devfreq", source.listEntries("/sys/class/devfreq").map { it.name })
                source
                    .listEntries("/sys/class/devfreq")
                    .filter { PLATFORM_GPU_REGEX.containsMatchIn(it.name) }
                    .forEach { df ->
                        val cur = readText(source, "${df.path}/cur_freq").orEmpty()
                        val minF = readText(source, "${df.path}/min_freq").orEmpty()
                        val maxF = readText(source, "${df.path}/max_freq").orEmpty()
                        val gov = readText(source, "${df.path}/governor").orEmpty()
                        val avail = readText(source, "${df.path}/available_frequencies").orEmpty()
                        appendLine("  ${df.name}: gov=$gov cur=$cur range=$minF..$maxF avail=[$avail]")
                    }

                appendSection(
                    "platform gpu",
                    source
                        .listEntries("/sys/devices/platform")
                        .map { it.name }
                        .filter { PLATFORM_GPU_REGEX.containsMatchIn(it) },
                )
                appendSection("kernel gpu", source.listEntries("/sys/kernel/gpu").map { it.name })
                readText(source, "/sys/kernel/gpu/gpu_available_frequencies")?.let {
                    appendLine("  gpu_available_frequencies=$it")
                }
                readText(source, "/sys/kernel/gpu/gpu_clock")?.let {
                    appendLine("  gpu_clock=$it")
                }
                appendSection("kgsl", source.listEntries("/sys/class/kgsl/kgsl-3d0").map { it.name })
                readText(source, "/sys/class/kgsl/kgsl-3d0/gpu_available_frequencies")?.let {
                    appendLine("  kgsl_freqs=$it")
                }
                appendSection("drm", source.listEntries("/sys/class/drm").map { it.name })
                appendSection("backlight", source.listEntries("/sys/class/backlight").map { it.name })

                appendLine("=== thermal ===")
                source
                    .listEntries("/sys/class/thermal")
                    .filter { it.name.startsWith("thermal_zone") }
                    .sortedBy { it.name }
                    .forEach { zone ->
                        val type = readText(source, "${zone.path}/type")
                        if (!type.isNullOrEmpty()) {
                            val temp = readText(source, "${zone.path}/temp").orEmpty()
                            val policy = readText(source, "${zone.path}/policy").orEmpty()
                            appendLine("${zone.path}: $type (temp=$temp policy=$policy)")
                        }
                    }

                appendSection(
                    "top-app cpuset",
                    source.listEntries("/dev/cpuset/top-app").map { it.name },
                )
                appendSection(
                    "top-app cgroup",
                    source.listEntries("/sys/fs/cgroup/top-app").map { it.name },
                )

                appendLine("=== bpf & kernel config ===")
                source
                    .runCommand("mount")
                    ?.lineSequence()
                    ?.filter { it.contains("bpf") || it.contains("tracefs") }
                    ?.forEach { appendLine(it) }
                readText(source, "/proc/sys/net/core/bpf_jit_enable", maxBytes = 64)
                    ?.let { appendLine("bpf_jit_enable=$it") }
                appendLine("btf_vmlinux_exists=${source.exists("/sys/kernel/btf/vmlinux")}")
                source
                    .runCommand("zcat /proc/config.gz 2>/dev/null | grep -E 'CONFIG_(BPF|UPROBE|BTF|WALT|UCLAMP)'")
                    ?.let { cfg ->
                        appendLine("=== kernel config flags ===")
                        appendLine(cfg)
                    }
            }
        writer.addText("hardware/sysfs_map.txt", sysfsMap)

        val summaryText =
            buildString {
                if (!hwDumpFromDaemon.isNullOrBlank()) {
                    appendLine(hwDumpFromDaemon.trimEnd())
                    appendLine()
                }
                append(sysfsMap)
            }
        writer.addText("hardware/summary.txt", summaryText)
    }

    private fun readText(
        source: LogSource,
        path: String,
        maxBytes: Int = 4096,
    ): String? =
        source
            .readBytes(path, maxBytes = maxBytes)
            ?.toString(Charsets.UTF_8)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun copyLocalDirFiles(
        writer: TarGzWriter,
        dir: File?,
        archiveDir: String,
        limit: Int,
    ) {
        if (dir == null || !dir.isDirectory) return
        val files = dir.listFiles { f -> f.isFile } ?: return
        files
            .sortedByDescending { it.name }
            .take(limit)
            .forEach { file ->
                runCatching { file.readBytes() }.getOrNull()?.let { bytes ->
                    writer.addBytes("$archiveDir/${file.name}", bytes)
                }
            }
    }

    private fun copyRecentRedactedTextOrBinary(
        source: LogSource,
        writer: TarGzWriter,
        dirPath: String,
        archiveDir: String,
        limit: Int,
    ) {
        source
            .listEntries(dirPath)
            .filter { !it.isDirectory }
            .sortedByDescending { it.lastModified }
            .take(limit)
            .forEach { entry ->
                val bytes = source.readBytes(entry.path) ?: return@forEach
                val target = "$archiveDir/${entry.name}"
                if (entry.name.endsWith(".txt") || entry.name.endsWith(".log")) {
                    val redacted = LogRedactor.redact(bytes.toString(Charsets.UTF_8))
                    writer.addText(target, redacted)
                } else {
                    writer.addBytes(target, bytes)
                }
            }
    }

    private fun StringBuilder.appendSection(
        title: String,
        entries: List<String>,
    ) {
        appendLine("=== $title ===")
        entries.forEach { appendLine(it) }
    }

    private fun copyFile(
        source: LogSource,
        writer: TarGzWriter,
        srcPath: String,
        archiveRelPath: String,
    ) {
        val bytes = source.readBytes(srcPath) ?: return
        writer.addBytes(archiveRelPath, bytes)
    }

    private fun copyRecentFiles(
        source: LogSource,
        writer: TarGzWriter,
        dirPath: String,
        archiveDir: String,
        limit: Int,
    ) {
        source
            .listEntries(dirPath)
            .filter { !it.isDirectory }
            .sortedByDescending { it.lastModified }
            .take(limit)
            .forEach { entry ->
                copyFile(source, writer, entry.path, "$archiveDir/${entry.name}")
            }
    }

    /**
     * Minimal streaming POSIX ustar .tar.gz writer with zero shell dependencies.
     */
    private class TarGzWriter(
        rawOut: OutputStream,
    ) : AutoCloseable {
        private val gzipOut = GZIPOutputStream(BufferedOutputStream(rawOut))
        private val nowSecs = System.currentTimeMillis() / 1000L

        fun addText(
            relPath: String,
            text: String,
        ) {
            val normalized = if (text.isEmpty() || text.endsWith("\n")) text else "$text\n"
            addBytes(relPath, normalized.toByteArray(Charsets.UTF_8))
        }

        fun addBytes(
            relPath: String,
            data: ByteArray,
        ) {
            val fullPath = "$ARCHIVE_ROOT/${relPath.trimStart('/')}"
            val header = buildUstarHeader(fullPath, data.size.toLong(), nowSecs)
            gzipOut.write(header)
            if (data.isNotEmpty()) {
                gzipOut.write(data)
                val remainder = data.size % TAR_BLOCK_SIZE
                if (remainder != 0) {
                    gzipOut.write(ByteArray(TAR_BLOCK_SIZE - remainder))
                }
            }
        }

        override fun close() {
            gzipOut.write(ByteArray(TAR_BLOCK_SIZE * 2))
            gzipOut.finish()
            gzipOut.close()
        }

        private fun buildUstarHeader(
            path: String,
            size: Long,
            mtimeSecs: Long,
        ): ByteArray {
            val header = ByteArray(TAR_BLOCK_SIZE)
            val pathBytes = path.toByteArray(Charsets.UTF_8)
            if (pathBytes.size <= NAME_FIELD_LEN) {
                pathBytes.copyInto(header, destinationOffset = 0)
            } else {
                val slashIdx =
                    (pathBytes.size - 1 downTo 1).firstOrNull { idx ->
                        pathBytes[idx] == '/'.code.toByte() &&
                            idx <= PREFIX_FIELD_LEN &&
                            (pathBytes.size - idx - 1) <= NAME_FIELD_LEN
                    }
                if (slashIdx != null) {
                    pathBytes.copyInto(header, destinationOffset = PREFIX_OFFSET, endIndex = slashIdx)
                    pathBytes.copyInto(
                        header,
                        destinationOffset = 0,
                        startIndex = slashIdx + 1,
                        endIndex = pathBytes.size,
                    )
                } else {
                    pathBytes.copyInto(header, destinationOffset = 0, endIndex = min(pathBytes.size, NAME_FIELD_LEN))
                }
            }

            writeAscii(header, 100, "0000644\u0000")
            writeAscii(header, 108, "0000000\u0000")
            writeAscii(header, 116, "0000000\u0000")
            writeAscii(header, 124, formatOctal(size, 11) + "\u0000")
            writeAscii(header, 136, formatOctal(mtimeSecs.coerceAtLeast(0L), 11) + "\u0000")
            for (i in 148 until 156) header[i] = ' '.code.toByte()
            header[156] = '0'.code.toByte()
            writeAscii(header, 257, "ustar\u000000")

            var checksum = 0
            for (b in header) checksum += b.toInt() and 0xFF
            writeAscii(header, 148, formatOctal(checksum.toLong(), 6) + "\u0000 ")
            return header
        }

        private fun writeAscii(
            buf: ByteArray,
            offset: Int,
            text: String,
        ) {
            val bytes = text.toByteArray(Charsets.US_ASCII)
            bytes.copyInto(buf, destinationOffset = offset)
        }

        private fun formatOctal(
            value: Long,
            width: Int,
        ): String = value.toString(8).padStart(width, '0')

        companion object {
            private const val TAR_BLOCK_SIZE = 512
            private const val NAME_FIELD_LEN = 100
            private const val PREFIX_OFFSET = 345
            private const val PREFIX_FIELD_LEN = 155
        }
    }
}
