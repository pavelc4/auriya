package dev.auriya.app.data.update

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val RELEASES_LATEST_API = "https://api.github.com/repos/pavelc4/auriya/releases/latest"
private const val FALLBACK_UPDATE_JSON_URL = "https://raw.githubusercontent.com/pavelc4/auriya/main/update.json"
private const val MODULE_PROP_PATH = "/data/adb/modules/auriya/module.prop"
private const val OTA_TEMP_ZIP = "/data/local/tmp/auriya-ota.zip"
private const val OTA_STATUS_FILE = "/data/local/tmp/auriya-ota.status"
private const val OTA_LOG_FILE = "/data/local/tmp/auriya-ota.log"
private const val MEMORY_CACHE_TTL_MS = 15L * 60L * 1000L
const val AUTO_UPDATE_COOLDOWN_MS = 6L * 60L * 60L * 1000L

@Immutable
sealed interface OtaCheckState {
    data object Idle : OtaCheckState

    data object Checking : OtaCheckState

    data class UpToDate(
        val installedVersion: String,
    ) : OtaCheckState

    data class Available(
        val release: ReleaseUpdate,
        val installedVersion: String,
        val hasRoot: Boolean,
    ) : OtaCheckState

    data class Error(
        val message: String,
    ) : OtaCheckState
}

@Immutable
sealed interface OtaInstallState {
    data object Idle : OtaInstallState

    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : OtaInstallState

    data object Verifying : OtaInstallState

    data class Flashing(
        val managerName: String,
    ) : OtaInstallState

    data class RebootRequired(
        val version: String,
    ) : OtaInstallState

    data object ApkInstallerOpened : OtaInstallState

    data class Failed(
        val message: String,
    ) : OtaInstallState
}

private data class InstalledVersionInfo(
    val version: String,
    val moduleVersionCode: Int?,
)

private data class RootInstaller(
    val displayName: String,
    val command: String,
)

class OtaUpdateManager private constructor(
    private val context: Context,
) {
    private val prefs = AppPrefs.getInstance(context)

    @Volatile
    private var cachedRelease: ReleaseUpdate? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    fun readAppVersionName(): String =
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "0.0.0"

    suspend fun checkForUpdates(force: Boolean = false): OtaCheckState =
        withContext(Dispatchers.IO) {
            val installed = readInstalledVersion(allowRootPrompt = force)
            val now = System.currentTimeMillis()
            val hasRoot = if (force) RootShell.hasRoot() else RootShell.hasCachedRoot()

            val cached = cachedRelease
            if (!force && cached != null && (now - cachedAtMs) < MEMORY_CACHE_TTL_MS) {
                return@withContext mapReleaseToState(cached, installed, hasRoot)
            }

            val release =
                fetchLatestRelease().getOrElse { err ->
                    return@withContext OtaCheckState.Error(
                        err.message ?: "Unable to check GitHub Releases",
                    )
                }

            cachedRelease = release
            cachedAtMs = now
            prefs.setLastUpdateCheckMs(now)
            mapReleaseToState(release, installed, hasRoot)
        }

    fun downloadAndInstallModule(release: ReleaseUpdate): Flow<OtaInstallState> =
        flow {
            val zipAsset = release.moduleZip
            if (zipAsset == null) {
                emit(OtaInstallState.Failed("Module zip asset was not found in this release."))
                return@flow
            }
            if (!RootShell.hasRoot()) {
                emit(OtaInstallState.Failed("Root access is required to flash the module package."))
                return@flow
            }

            val otaDir = File(context.cacheDir, "ota").apply { mkdirs() }
            val tempPart = File(otaDir, "${zipAsset.name}.part")
            val downloadedZip = File(otaDir, zipAsset.name)
            tempPart.delete()
            downloadedZip.delete()

            try {
                downloadAsset(zipAsset.downloadUrl, zipAsset.sizeBytes, tempPart) { downloaded, total ->
                    val progress =
                        if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    emit(OtaInstallState.Downloading(progress, downloaded, total))
                }
                if (!tempPart.renameTo(downloadedZip)) {
                    tempPart.copyTo(downloadedZip, overwrite = true)
                    tempPart.delete()
                }
            } catch (e: Exception) {
                tempPart.delete()
                downloadedZip.delete()
                emit(OtaInstallState.Failed("Download failed: ${e.message ?: "network error"}"))
                return@flow
            }

            emit(OtaInstallState.Verifying)
            val shaAsset = release.sha256Asset
            if (shaAsset != null) {
                val shaResult = fetchText(shaAsset.downloadUrl)
                if (shaResult.isSuccess) {
                    val expected = parseExpectedSha256(shaResult.getOrNull().orEmpty(), zipAsset.name)
                    if (expected != null) {
                        val actual =
                            FileInputStream(downloadedZip).use { input ->
                                computeSha256Hex(input)
                            }
                        if (!actual.equals(expected, ignoreCase = true)) {
                            downloadedZip.delete()
                            emit(
                                OtaInstallState.Failed(
                                    "SHA-256 verification failed for ${zipAsset.name}. Please try again.",
                                ),
                            )
                            return@flow
                        }
                    }
                }
            }

            val installer = detectRootInstaller()
            if (installer == null) {
                emit(
                    OtaInstallState.Failed(
                        "No supported root module installer (ksud, apd, or magisk) was found.",
                    ),
                )
                return@flow
            }

            emit(OtaInstallState.Flashing(installer.displayName))

            val staged =
                runCatching {
                    FileInputStream(downloadedZip).use { input ->
                        RootShell.openOutputStream(OTA_TEMP_ZIP).use { output ->
                            input.copyTo(output)
                        }
                    }
                }.isSuccess
            downloadedZip.delete()

            if (!staged) {
                emit(OtaInstallState.Failed("Could not stage update package to $OTA_TEMP_ZIP."))
                return@flow
            }

            // Detach module installation because customize.sh runs pm install on this package and replaces it mid-run.
            val launchCmd =
                "rm -f $OTA_STATUS_FILE $OTA_LOG_FILE && " +
                    "nohup sh -c '${installer.command} $OTA_TEMP_ZIP >$OTA_LOG_FILE 2>&1; " +
                    "echo \$? >$OTA_STATUS_FILE' </dev/null >/dev/null 2>&1 &"
            val launchExit = RootShell.exec(launchCmd)
            if (launchExit != 0) {
                RootShell.exec("rm -f $OTA_TEMP_ZIP")
                emit(OtaInstallState.Failed("Failed to start ${installer.displayName} installer."))
                return@flow
            }

            val statusCode = waitForDetachedInstallStatus()
            RootShell.exec("rm -f $OTA_TEMP_ZIP")

            when (statusCode) {
                0 -> emit(OtaInstallState.RebootRequired(release.version))
                null ->
                    emit(
                        OtaInstallState.Failed(
                            "Installer timed out. Check $OTA_LOG_FILE or flash the zip in your root manager.",
                        ),
                    )
                else -> {
                    val logTail =
                        RootShell
                            .readText(OTA_LOG_FILE)
                            ?.lines()
                            ?.takeLast(4)
                            ?.joinToString("\n")
                            ?.takeIf { it.isNotBlank() }
                    emit(
                        OtaInstallState.Failed(
                            logTail ?: "Module installer exited with code $statusCode.",
                        ),
                    )
                }
            }
        }.flowOn(Dispatchers.IO)

    fun downloadAndInstallApk(release: ReleaseUpdate): Flow<OtaInstallState> =
        flow {
            val apkAsset = release.managerApk
            if (apkAsset == null) {
                emit(OtaInstallState.Failed("APK asset was not found in this release."))
                return@flow
            }

            val otaDir = File(context.cacheDir, "ota").apply { mkdirs() }
            val tempPart = File(otaDir, "${apkAsset.name}.part")
            val apkFile = File(otaDir, "auriya-app.apk")
            tempPart.delete()
            apkFile.delete()

            try {
                downloadAsset(apkAsset.downloadUrl, apkAsset.sizeBytes, tempPart) { downloaded, total ->
                    val progress =
                        if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    emit(OtaInstallState.Downloading(progress, downloaded, total))
                }
                if (!tempPart.renameTo(apkFile)) {
                    tempPart.copyTo(apkFile, overwrite = true)
                    tempPart.delete()
                }
            } catch (e: Exception) {
                tempPart.delete()
                apkFile.delete()
                emit(OtaInstallState.Failed("APK download failed: ${e.message ?: "network error"}"))
                return@flow
            }

            val launched =
                runCatching {
                    val uri =
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            apkFile,
                        )
                    val intent =
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(intent)
                }.isSuccess

            if (launched) {
                emit(OtaInstallState.ApkInstallerOpened)
            } else {
                emit(OtaInstallState.Failed("Unable to launch Android package installer."))
            }
        }.flowOn(Dispatchers.IO)

    suspend fun rebootDevice(): Boolean =
        withContext(Dispatchers.IO) {
            if (!RootShell.hasRoot()) return@withContext false
            RootShell.exec("svc power reboot || reboot") == 0
        }

    private fun mapReleaseToState(
        release: ReleaseUpdate,
        installed: InstalledVersionInfo,
        hasRoot: Boolean,
    ): OtaCheckState {
        val available = isUpdateAvailable(installed.version, installed.moduleVersionCode, release)
        return if (available) {
            OtaCheckState.Available(
                release = release,
                installedVersion = installed.version,
                hasRoot = hasRoot,
            )
        } else {
            OtaCheckState.UpToDate(installedVersion = installed.version)
        }
    }

    private fun readInstalledVersion(allowRootPrompt: Boolean): InstalledVersionInfo {
        val appVersion = readAppVersionName()
        val modFile = File(MODULE_PROP_PATH)
        val content =
            if (modFile.canRead()) {
                runCatching { modFile.readText() }.getOrNull()
            } else if (allowRootPrompt || RootShell.hasCachedRoot()) {
                RootShell.readText(MODULE_PROP_PATH)
            } else {
                null
            }

        var moduleVersion: String? = null
        var moduleCode: Int? = null
        if (content != null) {
            for (line in content.lineSequence()) {
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("version=") -> {
                        val raw = trimmed.substringAfter("version=").trim()
                        val clean = SemVer.parse(raw)?.toString()
                        if (clean != null) moduleVersion = clean
                    }
                    trimmed.startsWith("versionCode=") -> {
                        moduleCode = trimmed.substringAfter("versionCode=").trim().toIntOrNull()
                    }
                }
            }
        }
        return InstalledVersionInfo(
            version = moduleVersion ?: appVersion,
            moduleVersionCode = moduleCode,
        )
    }

    private fun fetchLatestRelease(): Result<ReleaseUpdate> {
        val apiResponse = fetchText(RELEASES_LATEST_API, githubAccept = true)
        apiResponse.getOrNull()?.let { json ->
            parseGithubReleaseJson(json)?.let { return Result.success(it) }
        }

        // Fall back to raw update.json when GitHub REST API is rate limited or unavailable.
        val fallbackResponse = fetchText(FALLBACK_UPDATE_JSON_URL, githubAccept = false)
        fallbackResponse.getOrNull()?.let { json ->
            parseFallbackUpdateJson(json)?.let { return Result.success(it) }
        }

        val err = apiResponse.exceptionOrNull() ?: fallbackResponse.exceptionOrNull()
        return Result.failure(err ?: IllegalStateException("GitHub release metadata was unreadable"))
    }

    private fun fetchText(
        url: String,
        githubAccept: Boolean = false,
    ): Result<String> =
        runCatching {
            val connection =
                (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Auriya-Manager")
                    if (githubAccept) {
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    connectTimeout = 8_000
                    readTimeout = 8_000
                }
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    error("HTTP $code")
                }
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }

    private suspend inline fun downloadAsset(
        url: String,
        knownSizeBytes: Long,
        targetFile: File,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        if (!isSafeGithubUrl(url)) {
            error("Blocked untrusted download host")
        }
        val connection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Auriya-Manager")
                connectTimeout = 12_000
                readTimeout = 30_000
            }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                error("HTTP $code")
            }
            val total = connection.contentLengthLong.takeIf { it > 0L } ?: knownSizeBytes
            var downloaded = 0L
            var lastEmitMs = 0L
            connection.inputStream.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 100L || (total > 0L && downloaded >= total)) {
                            lastEmitMs = now
                            onProgress(downloaded, total)
                        }
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun detectRootInstaller(): RootInstaller? =
        when {
            RootShell.exec("[ -x /data/adb/ksu/bin/ksud ]") == 0 ->
                RootInstaller("KernelSU", "/data/adb/ksu/bin/ksud module install")
            RootShell.exec("command -v ksud >/dev/null 2>&1") == 0 ->
                RootInstaller("KernelSU", "ksud module install")
            RootShell.exec("[ -x /data/adb/ap/bin/apd ]") == 0 ->
                RootInstaller("APatch", "/data/adb/ap/bin/apd module install")
            RootShell.exec("command -v apd >/dev/null 2>&1") == 0 ->
                RootInstaller("APatch", "apd module install")
            RootShell.exec("command -v magisk >/dev/null 2>&1") == 0 ->
                RootInstaller("Magisk", "magisk --install-module")
            else -> null
        }

    private suspend fun waitForDetachedInstallStatus(): Int? {
        repeat(150) {
            delay(600L)
            val status = RootShell.readText(OTA_STATUS_FILE)?.trim()
            if (!status.isNullOrEmpty()) {
                return status.toIntOrNull()
            }
        }
        return null
    }

    companion object {
        @Volatile
        private var instance: OtaUpdateManager? = null

        fun getInstance(context: Context): OtaUpdateManager =
            instance ?: synchronized(this) {
                instance ?: OtaUpdateManager(context.applicationContext).also { instance = it }
            }
    }
}
