package dev.auriya.app.ui.update

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.auriya.app.R
import dev.auriya.app.data.RootShell
import dev.auriya.app.data.update.OtaSheetState
import dev.auriya.app.data.update.OtaTarget
import dev.auriya.app.data.update.OtaUpdateManager
import dev.auriya.app.data.update.ReleaseAsset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class OtaSheetMode {
    VERSION_OVERVIEW,
    UPDATE_PROMPT,
}

@Stable
internal class OtaSheetController(
    private val updateManager: OtaUpdateManager,
    private val scope: CoroutineScope,
    initialAvailable: OtaSheetState.Available?,
    initialMode: OtaSheetMode,
    private val previewPrompt: Boolean,
) {
    var state by mutableStateOf<OtaSheetState>(initialAvailable ?: OtaSheetState.Checking)
        private set

    var mode by mutableStateOf(if (initialAvailable != null) OtaSheetMode.UPDATE_PROMPT else initialMode)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    var downloadedBytes by mutableLongStateOf(0L)
        private set

    var totalBytes by mutableLongStateOf(0L)
        private set

    val installedVersion: String = updateManager.readCleanInstalledVersion()

    private var activeJob: Job? = null

    val isBusy: Boolean
        get() =
            state is OtaSheetState.Downloading ||
                state is OtaSheetState.Verifying ||
                state is OtaSheetState.Flashing

    fun showPrompt() {
        mode = OtaSheetMode.UPDATE_PROMPT
    }

    fun refresh(force: Boolean) {
        if (isBusy) return
        state = OtaSheetState.Checking
        scope.launch {
            state =
                if (previewPrompt) {
                    updateManager.fetchPreviewReleaseState(hasRoot = RootShell.hasCachedRoot())
                } else {
                    updateManager.checkForUpdates(force = force)
                }
        }
    }

    fun installPrimary(
        context: Context,
        available: OtaSheetState.Available,
        onOpenUrl: (String) -> Unit,
    ) {
        if (available.isPreview) {
            Toast
                .makeText(
                    context,
                    context.getString(R.string.ota_preview_install_notice),
                    Toast.LENGTH_SHORT,
                ).show()
            return
        }
        when (val target = available.primaryTarget) {
            is OtaTarget.ModuleZip ->
                launchInstall {
                    updateManager.installModuleZip(
                        available = available,
                        zip = target.zip,
                        sha256Asset = target.sha256,
                        onPhase = { state = it },
                        onProgress = ::updateProgress,
                    )
                }
            is OtaTarget.ManagerApk -> installApkAsset(context, available, target.apk)
            is OtaTarget.BrowserRelease -> onOpenUrl(target.url)
        }
    }

    fun installApkAsset(
        context: Context,
        available: OtaSheetState.Available,
        apk: ReleaseAsset,
    ) {
        if (available.isPreview) {
            Toast
                .makeText(
                    context,
                    context.getString(R.string.ota_preview_install_notice),
                    Toast.LENGTH_SHORT,
                ).show()
            return
        }
        launchInstall {
            updateManager.installApk(
                available = available,
                apk = apk,
                onPhase = { state = it },
                onProgress = ::updateProgress,
            )
        }
    }

    fun reboot() {
        scope.launch {
            updateManager.rebootDevice()
        }
    }

    private fun launchInstall(block: suspend () -> OtaSheetState) {
        if (isBusy) return
        progress = 0f
        downloadedBytes = 0L
        totalBytes = 0L
        activeJob?.cancel()
        activeJob =
            scope.launch {
                state = block()
            }
    }

    private fun updateProgress(
        fraction: Float,
        downloaded: Long,
        total: Long,
    ) {
        progress = fraction
        downloadedBytes = downloaded
        totalBytes = total
    }
}
