package dev.auriya.app.data.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.auriya.app.R
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.RootShell
import dev.auriya.app.data.update.UpdateChannel.NIGHTLY
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
const val AUTO_UPDATE_COOLDOWN_MS = 2L * 60L * 60L * 1000L
const val OTA_SNOOZE_DURATION_MS = 24L * 60L * 60L * 1000L

sealed interface OtaSheetState {
    data object Checking : OtaSheetState

    data class UpToDate(
        val installedVersion: String,
    ) : OtaSheetState

    data class CheckFailed(
        val message: String,
    ) : OtaSheetState

    data class Available(
        val release: ReleaseUpdate,
        val installedVersion: String,
        val primaryTarget: OtaTarget,
        val secondaryApk: ReleaseAsset?,
        val errorMessage: String? = null,
        val isPreview: Boolean = false,
    ) : OtaSheetState

    data class Downloading(
        val assetName: String,
    ) : OtaSheetState

    data class Verifying(
        val assetName: String,
    ) : OtaSheetState

    data class Flashing(
        val managerName: String,
    ) : OtaSheetState

    data class RebootRequired(
        val version: String,
    ) : OtaSheetState

    data object ApkInstallerOpened : OtaSheetState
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
    private val otaApiBaseUrl: String by lazy {
        context.getString(R.string.ota_api_url).trim().trimEnd('/')
    }

    @Volatile
    private var cachedRelease: ReleaseUpdate? = null

    @Volatile
    private var cachedReleaseChannel: UpdateChannel? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    fun readAppVersionName(): String =
        runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
                .versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "0.0.0"

    fun readCleanInstalledVersion(): String = cleanDisplayVersion(readAppVersionName())

    suspend fun checkForUpdates(force: Boolean = false): OtaSheetState =
        withContext(Dispatchers.IO) {
            val channel = prefs.readUpdateChannel()
            val installed = readInstalledVersion(allowRootPrompt = force)
            val now = System.currentTimeMillis()
            val hasRoot = if (force) RootShell.hasRoot() else RootShell.hasCachedRoot()

            if (cachedReleaseChannel != channel) {
                cachedRelease = null
                cachedReleaseChannel = channel
            }
            val cached = cachedRelease
            if (!force && cached != null && (now - cachedAtMs) < MEMORY_CACHE_TTL_MS) {
                return@withContext mapReleaseToState(cached, installed, hasRoot)
            }

            val (release, rawJson) =
                (if (channel == NIGHTLY) fetchLatestNightlyRelease() else fetchLatestReleaseWithRaw()).getOrElse { err ->
                    return@withContext OtaSheetState.CheckFailed(
                        err.message ?: "Unable to check GitHub Releases",
                    )
                }

            cachedRelease = release
            cachedReleaseChannel = channel
            cachedAtMs = now
            prefs.setLastUpdateCheckMs(now)
            val mapped = mapReleaseToState(release, installed, hasRoot)
            if (channel == NIGHTLY) {
                prefs.clearCachedReleaseJson()
            } else if (mapped is OtaSheetState.Available) {
                prefs.saveCachedReleaseJson(rawJson)
            } else {
                prefs.clearCachedReleaseJson()
            }
            mapped
        }

    suspend fun evaluateCachedRelease(): OtaSheetState.Available? =
        withContext(Dispatchers.IO) {
            if (prefs.readUpdateChannel() == NIGHTLY) return@withContext null
            val raw = prefs.readCachedReleaseJson()
            if (raw.isBlank()) return@withContext null
            val release = parseGithubReleaseJson(raw) ?: parseFallbackUpdateJson(raw) ?: return@withContext null
            val installed = readInstalledVersion(allowRootPrompt = false)
            val state = mapReleaseToState(release, installed, RootShell.hasCachedRoot())
            if (state is OtaSheetState.Available) {
                state
            } else {
                prefs.clearCachedReleaseJson()
                null
            }
        }

    /** Loads the real latest GitHub release so the developer preview renders its actual notes and assets. */
    suspend fun fetchPreviewReleaseState(hasRoot: Boolean): OtaSheetState =
        withContext(Dispatchers.IO) {
            val installed = readInstalledVersion(allowRootPrompt = false)
            val now = System.currentTimeMillis()
            val memory = cachedRelease?.takeIf { (now - cachedAtMs) < MEMORY_CACHE_TTL_MS && it.changelog.isNotBlank() }
            val persisted =
                prefs
                    .readCachedReleaseJson()
                    .takeIf { it.isNotBlank() }
                    ?.let { parseGithubReleaseJson(it) }
                    ?.takeIf { it.changelog.isNotBlank() }
            val release =
                memory ?: persisted ?: fetchLatestReleaseWithRaw().getOrElse { err ->
                    return@withContext OtaSheetState.CheckFailed(
                        err.message ?: "Unable to check GitHub Releases",
                    )
                }.first.also {
                    cachedRelease = it
                    cachedAtMs = now
                }
            val primaryTarget = resolvePrimaryTarget(release, hasRoot)
            val secondaryApk = if (primaryTarget is OtaTarget.ModuleZip) release.managerApk else null
            OtaSheetState.Available(
                release = release,
                installedVersion = installed.version,
                primaryTarget = primaryTarget,
                secondaryApk = secondaryApk,
                isPreview = true,
            )
        }

    suspend fun installModuleZip(
        available: OtaSheetState.Available,
        zip: ReleaseAsset,
        sha256Asset: ReleaseAsset?,
        onPhase: (OtaSheetState) -> Unit,
        onProgress: (Float, Long, Long) -> Unit,
    ): OtaSheetState =
        withContext(Dispatchers.IO) {
            if (!RootShell.hasRoot()) {
                return@withContext available.copy(errorMessage = "Root access is required to flash the module package.")
            }

            onPhase(OtaSheetState.Downloading(zip.name))
            val downloadedZip =
                runCatching {
                    downloadToOtaCache(zip, zip.name, onProgress)
                }.getOrElse { err ->
                    return@withContext available.copy(
                        errorMessage = "Download failed: ${err.message ?: "network error"}",
                    )
                }

            onPhase(OtaSheetState.Verifying(zip.name))
            val shaMismatch = verifySha256IfPresent(downloadedZip, zip.name, sha256Asset)
            if (shaMismatch != null) {
                downloadedZip.delete()
                return@withContext available.copy(errorMessage = shaMismatch)
            }

            val installer = detectRootInstaller()
            if (installer == null) {
                downloadedZip.delete()
                return@withContext available.copy(
                    errorMessage = "No supported root module installer (ksud, apd, or magisk) was found.",
                )
            }

            onPhase(OtaSheetState.Flashing(installer.displayName))
            val staged =
                runCatching {
                    FileInputStream(downloadedZip).use { input ->
                        RootShell.openOutputStream(OTA_TEMP_ZIP).use { output -> input.copyTo(output) }
                    }
                }.isSuccess
            downloadedZip.delete()

            if (!staged) {
                return@withContext available.copy(errorMessage = "Could not stage update package to $OTA_TEMP_ZIP.")
            }

            // Detach module installation because customize.sh runs pm install on this package and replaces it mid-run.
            val launchCmd =
                "rm -f $OTA_STATUS_FILE $OTA_LOG_FILE && " +
                    "nohup sh -c '${installer.command} $OTA_TEMP_ZIP >$OTA_LOG_FILE 2>&1; " +
                    "echo \$? >$OTA_STATUS_FILE' </dev/null >/dev/null 2>&1 &"
            if (RootShell.exec(launchCmd) != 0) {
                RootShell.exec("rm -f $OTA_TEMP_ZIP")
                return@withContext available.copy(errorMessage = "Failed to start ${installer.displayName} installer.")
            }

            val exitCode = waitForDetachedInstallStatus()
            RootShell.exec("rm -f $OTA_TEMP_ZIP")
            when (exitCode) {
                0 -> OtaSheetState.RebootRequired(available.release.version)
                null ->
                    available.copy(
                        errorMessage = "Installer timed out. Check $OTA_LOG_FILE or flash the zip in your root manager.",
                    )
                else -> {
                    val logTail =
                        RootShell
                            .readText(OTA_LOG_FILE)
                            ?.lines()
                            ?.takeLast(4)
                            ?.joinToString("\n")
                            ?.takeIf { it.isNotBlank() }
                    available.copy(errorMessage = logTail ?: "Module installer exited with code $exitCode.")
                }
            }
        }

    suspend fun installApk(
        available: OtaSheetState.Available,
        apk: ReleaseAsset,
        onPhase: (OtaSheetState) -> Unit,
        onProgress: (Float, Long, Long) -> Unit,
    ): OtaSheetState =
        withContext(Dispatchers.IO) {
            onPhase(OtaSheetState.Downloading(apk.name))
            val apkFile =
                runCatching {
                    downloadToOtaCache(apk, "auriya-app.apk", onProgress)
                }.getOrElse { err ->
                    return@withContext available.copy(
                        errorMessage = "APK download failed: ${err.message ?: "network error"}",
                    )
                }

            val launched =
                runCatching {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
                    val intent =
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(intent)
                }.isSuccess

            if (launched) {
                OtaSheetState.ApkInstallerOpened
            } else {
                available.copy(errorMessage = "Unable to launch Android package installer.")
            }
        }

    suspend fun rebootDevice(): Boolean =
        withContext(Dispatchers.IO) {
            RootShell.hasRoot() && RootShell.exec("svc power reboot || reboot") == 0
        }

    private fun mapReleaseToState(
        release: ReleaseUpdate,
        installed: InstalledVersionInfo,
        hasRoot: Boolean,
    ): OtaSheetState {
        if (!isUpdateAvailable(installed.version, installed.moduleVersionCode, release)) {
            return OtaSheetState.UpToDate(installedVersion = installed.version)
        }
        val primaryTarget = resolvePrimaryTarget(release, hasRoot)
        val secondaryApk = if (primaryTarget is OtaTarget.ModuleZip) release.managerApk else null
        return OtaSheetState.Available(
            release = release,
            installedVersion = installed.version,
            primaryTarget = primaryTarget,
            secondaryApk = secondaryApk,
        )
    }

    private fun readInstalledVersion(allowRootPrompt: Boolean): InstalledVersionInfo {
        val appVersion = readCleanInstalledVersion()
        val content = readModulePropText(allowRootPrompt) ?: return InstalledVersionInfo(appVersion, null)

        var moduleVersion: String? = null
        var moduleCode: Int? = null
        for (line in content.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("version=")) {
                moduleVersion = SemVer.parse(trimmed.substringAfter("version=").trim())?.toString()
            } else if (trimmed.startsWith("versionCode=")) {
                moduleCode = trimmed.substringAfter("versionCode=").trim().toIntOrNull()
            }
        }
        return InstalledVersionInfo(version = moduleVersion ?: appVersion, moduleVersionCode = moduleCode)
    }

    private fun readModulePropText(allowRootPrompt: Boolean): String? {
        val modFile = File(MODULE_PROP_PATH)
        if (modFile.canRead()) {
            return runCatching { modFile.readText() }.getOrNull()
        }
        return if (allowRootPrompt || RootShell.hasCachedRoot()) {
            RootShell.readText(MODULE_PROP_PATH)
        } else {
            null
        }
    }

    private fun fetchLatestReleaseWithRaw(): Result<Pair<ReleaseUpdate, String>> {
        val apiResponse = fetchText(RELEASES_LATEST_API, githubAccept = true)
        apiResponse.getOrNull()?.let { json ->
            parseGithubReleaseJson(json)?.let { parsed ->
                val asset = parsed.changelogAsset
                val release =
                    if (parsed.changelog.isBlank() && asset != null) {
                        parsed.copy(changelog = fetchText(asset.downloadUrl).getOrNull()?.trim().orEmpty())
                    } else {
                        parsed
                    }
                return Result.success(release to json)
            }
        }

        // Fall back to raw update.json when GitHub REST API is rate limited or unavailable.
        val fallbackResponse = fetchText(FALLBACK_UPDATE_JSON_URL, githubAccept = false)
        fallbackResponse.getOrNull()?.let { json ->
            parseFallbackUpdateJson(json)?.let { fallback ->
                // update.json carries no notes, so try the release markdown from the tagged tree.
                val notesUrl =
                    if (isMarkdownReleaseUrl(fallback.htmlUrl)) {
                        fallback.htmlUrl
                    } else {
                        "https://raw.githubusercontent.com/pavelc4/auriya/${fallback.tagName}/RELEASE.md"
                    }
                val notes = fetchText(notesUrl).getOrNull()?.trim().orEmpty()
                return Result.success(fallback.copy(changelog = notes) to json)
            }
        }

        val err = apiResponse.exceptionOrNull() ?: fallbackResponse.exceptionOrNull()
        return Result.failure(err ?: IllegalStateException("GitHub release metadata was unreadable"))
    }

    private fun fetchLatestNightlyRelease(): Result<Pair<ReleaseUpdate, String>> {
        if (otaApiBaseUrl.isEmpty()) {
            return Result.failure(IllegalStateException("OTA_API_URL is not configured in this build"))
        }
        val latestUrl = "$otaApiBaseUrl/api/channels/nightly/latest"
        return fetchText(latestUrl).mapCatching { json ->
            val release =
                parseNightlyOtaJson(json, otaApiBaseUrl)
                    ?: error("Nightly OTA manifest was invalid")
            release to json
        }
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
                if (code !in 200..299) error("HTTP $code")
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }

    private fun downloadToOtaCache(
        asset: ReleaseAsset,
        targetFileName: String,
        onProgress: (Float, Long, Long) -> Unit,
    ): File {
        asset.localPath?.let { path ->
            val source = File(path)
            if (!source.isFile) error("Cached update asset is missing")
            val target = File(context.cacheDir, "ota/$targetFileName")
            target.parentFile?.mkdirs()
            source.copyTo(target, overwrite = true)
            onProgress(1f, target.length(), target.length())
            return target
        }
        if (!isSafeOtaUrl(asset.downloadUrl, otaApiBaseUrl)) error("Blocked untrusted download host")

        val otaDir = File(context.cacheDir, "ota").apply { mkdirs() }
        val tempPart = File(otaDir, "$targetFileName.part")
        val targetFile = File(otaDir, targetFileName)
        tempPart.delete()
        targetFile.delete()

        val connection =
            (URL(asset.downloadUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Auriya-Manager")
                connectTimeout = 12_000
                readTimeout = 30_000
            }

        try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")

            val total = connection.contentLengthLong.takeIf { it > 0L } ?: asset.sizeBytes
            var downloaded = 0L
            var lastEmitMs = 0L

            connection.inputStream.use { input ->
                FileOutputStream(tempPart).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 100L || (total > 0L && downloaded >= total)) {
                            lastEmitMs = now
                            val fraction = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                            onProgress(fraction, downloaded, total)
                        }
                    }
                    output.flush()
                }
            }
            if (!tempPart.renameTo(targetFile)) {
                tempPart.copyTo(targetFile, overwrite = true)
                tempPart.delete()
            }
            return targetFile
        } catch (t: Throwable) {
            tempPart.delete()
            targetFile.delete()
            throw t
        } finally {
            connection.disconnect()
        }
    }

    private fun verifySha256IfPresent(
        file: File,
        expectedName: String,
        shaAsset: ReleaseAsset?,
    ): String? {
        if (shaAsset == null) return null
        val inline = shaAsset.sha256?.takeIf { it.length == 64 }
        val expected =
            inline ?: run {
                val shaBody =
                    shaAsset.localPath?.let { runCatching { File(it).readText() }.getOrNull() }
                        ?: fetchText(shaAsset.downloadUrl).getOrNull()
                        ?: return null
                parseExpectedSha256(shaBody, expectedName) ?: return null
            }
        val actual = FileInputStream(file).use { computeSha256Hex(it) }
        return if (actual.equals(expected, ignoreCase = true)) {
            null
        } else {
            "SHA-256 verification failed for $expectedName. Please try again."
        }
    }

    private fun detectRootInstaller(): RootInstaller? {
        val bin =
            RootShell
                .run("for p in /data/adb/ksu/bin/ksud ksud /data/adb/ap/bin/apd apd magisk; do command -v \"\$p\" 2>/dev/null && break; done")
                .lineSequence()
                .firstOrNull()
                ?.trim()
                .orEmpty()
        return when {
            bin.endsWith("ksud") -> RootInstaller("KernelSU", "$bin module install")
            bin.endsWith("apd") -> RootInstaller("APatch", "$bin module install")
            bin.endsWith("magisk") -> RootInstaller("Magisk", "$bin --install-module")
            else -> null
        }
    }

    private suspend fun waitForDetachedInstallStatus(): Int? {
        repeat(150) {
            delay(600L)
            val status = RootShell.readText(OTA_STATUS_FILE)?.trim()
            if (!status.isNullOrEmpty()) return status.toIntOrNull()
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
