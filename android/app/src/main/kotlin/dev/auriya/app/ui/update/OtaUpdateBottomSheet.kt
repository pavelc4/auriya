package dev.auriya.app.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.auriya.app.R
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.update.OtaSheetState
import dev.auriya.app.data.update.OtaTarget
import dev.auriya.app.data.update.OtaUpdateManager
import dev.auriya.app.data.update.ReleaseAsset
import dev.auriya.app.data.update.formatBytes
import dev.auriya.app.data.update.isSafeGithubUrl
import dev.auriya.app.ui.components.AuriyaDragHandle
import dev.auriya.app.ui.components.AuriyaLoadingIndicator
import dev.auriya.app.ui.components.LinearWavyProgress
import dev.auriya.app.ui.components.MaterialShapes
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.ExpTitleTypography
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val RELEASES_FALLBACK_URL = "https://github.com/pavelc4/auriya/releases/latest"

private val SheetTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val CardXlShape = RoundedCornerShape(AuriyaTokens.rounding.xl)
private val CardLargeShape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased)
private val AppIconShape = RoundedCornerShape(12.dp)

@Stable
private class OtaSheetController(
    private val updateManager: OtaUpdateManager,
    private val scope: CoroutineScope,
    initialAvailable: OtaSheetState.Available?,
) {
    var state by mutableStateOf<OtaSheetState>(initialAvailable ?: OtaSheetState.Checking)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    var downloadedBytes by mutableLongStateOf(0L)
        private set

    var totalBytes by mutableLongStateOf(0L)
        private set

    private var activeJob: Job? = null

    val isBusy: Boolean
        get() =
            state is OtaSheetState.Downloading ||
                state is OtaSheetState.Verifying ||
                state is OtaSheetState.Flashing

    fun refresh(force: Boolean) {
        if (isBusy) return
        state = OtaSheetState.Checking
        scope.launch {
            state = updateManager.checkForUpdates(force = force)
        }
    }

    fun installPrimary(
        available: OtaSheetState.Available,
        onOpenUrl: (String) -> Unit,
    ) {
        when (val target = available.primaryTarget) {
            is OtaTarget.ModuleZip -> launchInstall {
                updateManager.installModuleZip(
                    available = available,
                    zip = target.zip,
                    sha256Asset = target.sha256,
                    onPhase = { state = it },
                    onProgress = ::updateProgress,
                )
            }
            is OtaTarget.ManagerApk -> installApkAsset(available, target.apk)
            is OtaTarget.BrowserRelease -> onOpenUrl(target.url)
        }
    }

    fun installApkAsset(
        available: OtaSheetState.Available,
        apk: ReleaseAsset,
    ) {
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

@Composable
fun OtaUpdateBottomSheet(
    onDismiss: () -> Unit,
    initialAvailable: OtaSheetState.Available? = null,
    forceCheck: Boolean = false,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateManager = remember(context) { OtaUpdateManager.getInstance(context) }
    val appPrefs = remember(context) { AppPrefs.getInstance(context) }
    val controller =
        remember(updateManager, scope, initialAvailable) {
            OtaSheetController(updateManager, scope, initialAvailable)
        }
    val motionScheme = MaterialTheme.motionScheme

    LaunchedEffect(controller, forceCheck) {
        if (initialAvailable == null) {
            controller.refresh(force = forceCheck)
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!controller.isBusy) onDismiss() },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !controller.isBusy),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        dragHandle = { AuriyaDragHandle() },
        shape = SheetTopShape,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OtaSheetHeader(state = controller.state)

            AnimatedContent(
                targetState = controller.state,
                contentKey = { it::class },
                transitionSpec = {
                    fadeIn(animationSpec = motionScheme.defaultEffectsSpec())
                        .togetherWith(fadeOut(animationSpec = motionScheme.defaultEffectsSpec()))
                },
                label = "OtaSheetStateTransition",
            ) { s ->
                when (s) {
                    OtaSheetState.Checking -> OtaCheckingCard()

                    is OtaSheetState.UpToDate ->
                        OtaUpToDateCard(
                            installedVersion = s.installedVersion,
                            onCheckAgain = { controller.refresh(force = true) },
                            onOpenReleases = { openExternalUrl(context, RELEASES_FALLBACK_URL) },
                            onClose = onDismiss,
                        )

                    is OtaSheetState.CheckFailed ->
                        OtaErrorCard(
                            message = s.message,
                            onRetry = { controller.refresh(force = true) },
                            onOpenReleases = { openExternalUrl(context, RELEASES_FALLBACK_URL) },
                        )

                    is OtaSheetState.Available ->
                        OtaAvailableCard(
                            available = s,
                            onPrimaryClick = {
                                controller.installPrimary(s) { url -> openExternalUrl(context, url) }
                            },
                            onApkOnlyClick =
                                s.secondaryApk?.let { apk ->
                                    { controller.installApkAsset(s, apk) }
                                },
                            onOpenReleasePage = { openExternalUrl(context, s.release.htmlUrl) },
                            onSnooze = {
                                appPrefs.setSnoozedUpdateTag(s.release.tagName)
                                onDismiss()
                            },
                        )

                    is OtaSheetState.Downloading ->
                        OtaDownloadingCard(
                            assetName = s.assetName,
                            progressProvider = { controller.progress },
                            downloadedProvider = { controller.downloadedBytes },
                            totalProvider = { controller.totalBytes },
                        )

                    is OtaSheetState.Verifying ->
                        OtaStepCard(text = stringResource(R.string.ota_verifying_sha256))

                    is OtaSheetState.Flashing ->
                        OtaStepCard(text = stringResource(R.string.ota_flashing_module, s.managerName))

                    is OtaSheetState.RebootRequired ->
                        OtaRebootCard(
                            version = s.version,
                            onReboot = { controller.reboot() },
                            onLater = onDismiss,
                        )

                    OtaSheetState.ApkInstallerOpened ->
                        OtaApkOpenedCard(onClose = onDismiss)
                }
            }
        }
    }
}

@Composable
private fun OtaSheetHeader(state: OtaSheetState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(56.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, MaterialShapes.Cookie9),
        ) {
            Icon(
                imageVector = Icons.Filled.SystemUpdateAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(26.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val titleRes =
                when (state) {
                    is OtaSheetState.Available,
                    is OtaSheetState.Downloading,
                    is OtaSheetState.Verifying,
                    is OtaSheetState.Flashing,
                    is OtaSheetState.RebootRequired,
                    OtaSheetState.ApkInstallerOpened,
                    -> R.string.ota_title_available
                    is OtaSheetState.UpToDate -> R.string.ota_title_up_to_date
                    is OtaSheetState.CheckFailed -> R.string.ota_title_error
                    OtaSheetState.Checking -> R.string.ota_title_checking
                }
            Text(
                text = stringResource(titleRes),
                style = ExpTitleTypography.titleMedium,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (state is OtaSheetState.Available) {
                Text(
                    text = "v${state.installedVersion} -> v${state.release.version}",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Text(
                    text = stringResource(R.string.ota_subtitle_github),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OtaCheckingCard() {
    Surface(
        shape = CardXlShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AuriyaLoadingIndicator(size = 32.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.ota_checking_message),
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.ota_checking_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OtaUpToDateCard(
    installedVersion: String,
    onCheckAgain: () -> Unit,
    onOpenReleases: () -> Unit,
    onClose: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            shape = CardXlShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.ota_up_to_date_body, installedVersion),
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.ota_up_to_date_sub),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton(
                onClick = onCheckAgain,
                shape = CardLargeShape,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_check_again),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
            Button(
                onClick = onClose,
                shape = CardLargeShape,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_done),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        TextButton(
            onClick = onOpenReleases,
            modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.ota_action_view_github),
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun OtaErrorCard(
    message: String,
    onRetry: () -> Unit,
    onOpenReleases: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            shape = CardXlShape,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(26.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.ota_error_headline),
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton(
                onClick = onOpenReleases,
                shape = CardLargeShape,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_view_github),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
            Button(
                onClick = onRetry,
                shape = CardLargeShape,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_retry),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun OtaAvailableCard(
    available: OtaSheetState.Available,
    onPrimaryClick: () -> Unit,
    onApkOnlyClick: (() -> Unit)?,
    onOpenReleasePage: () -> Unit,
    onSnooze: () -> Unit,
) {
    val release = available.release
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            shape = CardXlShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_changelog_heading),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (release.changelog.isNotBlank()) {
                    ReleaseNotesContent(markdown = release.changelog)
                } else {
                    Text(
                        text = stringResource(R.string.ota_changelog_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        TargetAssetSummaryCard(target = available.primaryTarget)

        available.errorMessage?.let { errMsg ->
            Surface(
                shape = CardLargeShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        val primaryLabelRes =
            when (available.primaryTarget) {
                is OtaTarget.ModuleZip -> R.string.ota_action_flash_module
                is OtaTarget.ManagerApk -> R.string.ota_action_install_apk
                is OtaTarget.BrowserRelease -> R.string.ota_action_view_github
            }

        Button(
            onClick = onPrimaryClick,
            shape = CardLargeShape,
            contentPadding = PaddingValues(vertical = 14.dp, horizontal = 20.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            Text(
                text = stringResource(primaryLabelRes),
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onApkOnlyClick != null) {
                FilledTonalButton(
                    onClick = onApkOnlyClick,
                    shape = CardLargeShape,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_action_apk_only),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            OutlinedButton(
                onClick = onOpenReleasePage,
                shape = CardLargeShape,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_github),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onSnooze,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_later),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun TargetAssetSummaryCard(target: OtaTarget) {
    val asset: ReleaseAsset
    val modeLabelRes: Int
    when (target) {
        is OtaTarget.ModuleZip -> {
            asset = target.zip
            modeLabelRes = R.string.ota_package_mode_module
        }
        is OtaTarget.ManagerApk -> {
            asset = target.apk
            modeLabelRes = R.string.ota_package_mode_apk
        }
        is OtaTarget.BrowserRelease -> return
    }

    Surface(
        shape = CardLargeShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AsyncImage(
                model = R.drawable.icon,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(AppIconShape),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = asset.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val modeLabel = stringResource(modeLabelRes)
                val sizeText = formatBytes(asset.sizeBytes)
                Text(
                    text = if (sizeText.isNotEmpty()) "$modeLabel · $sizeText" else modeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OtaDownloadingCard(
    assetName: String,
    progressProvider: () -> Float,
    downloadedProvider: () -> Long,
    totalProvider: () -> Long,
) {
    val progress = progressProvider()
    val downloadedText = formatBytes(downloadedProvider())
    val totalText = formatBytes(totalProvider())
    val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
    val label =
        if (totalText.isNotEmpty() && downloadedText.isNotEmpty()) {
            "$assetName · $downloadedText / $totalText ($percent%)"
        } else {
            stringResource(R.string.ota_downloading_simple)
        }

    Surface(
        shape = CardLargeShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            LinearWavyProgress(
                progress = progress,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OtaStepCard(text: String) {
    Surface(
        shape = CardLargeShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AuriyaLoadingIndicator(size = 24.dp)
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun OtaRebootCard(
    version: String,
    onReboot: () -> Unit,
    onLater: () -> Unit,
) {
    Surface(
        shape = CardXlShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.RestartAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.ota_reboot_required_title, version),
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = stringResource(R.string.ota_reboot_required_sub),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onLater,
                    shape = CardLargeShape,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_action_later),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Button(
                    onClick = onReboot,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    shape = CardLargeShape,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_action_reboot_now),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun OtaApkOpenedCard(onClose: () -> Unit) {
    Surface(
        shape = CardXlShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.ota_apk_installer_opened),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            FilledTonalButton(
                onClick = onClose,
                shape = CardLargeShape,
                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_done),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

private fun openExternalUrl(
    context: Context,
    url: String,
) {
    if (!isSafeGithubUrl(url)) return
    runCatching {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(intent)
    }
}
