package dev.auriya.app.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.auriya.app.R
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.update.OTA_SNOOZE_DURATION_MS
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
import dev.auriya.app.ui.components.itemShapeFor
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
private val HeroAppShape = RoundedCornerShape(20.dp)
private val AppIconShape = RoundedCornerShape(12.dp)
private val ActionBadgeShape = RoundedCornerShape(12.dp)

enum class OtaSheetMode {
    VERSION_OVERVIEW,
    UPDATE_PROMPT,
}

@Stable
private class OtaSheetController(
    private val updateManager: OtaUpdateManager,
    private val scope: CoroutineScope,
    initialAvailable: OtaSheetState.Available?,
    initialMode: OtaSheetMode,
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

    val installedVersion: String = updateManager.readAppVersionName().trimStart('v', 'V')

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
            state = updateManager.checkForUpdates(force = force)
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

@Composable
fun OtaUpdateBottomSheet(
    onDismiss: () -> Unit,
    initialAvailable: OtaSheetState.Available? = null,
    mode: OtaSheetMode = OtaSheetMode.VERSION_OVERVIEW,
    forceCheck: Boolean = false,
    onOpenSupport: (() -> Unit)? = null,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateManager = remember(context) { OtaUpdateManager.getInstance(context) }
    val appPrefs = remember(context) { AppPrefs.getInstance(context) }
    val controller =
        remember(updateManager, scope, initialAvailable, mode) {
            OtaSheetController(updateManager, scope, initialAvailable, mode)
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
        AnimatedContent(
            targetState = controller.mode,
            transitionSpec = {
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec())
                    .togetherWith(fadeOut(animationSpec = motionScheme.defaultEffectsSpec()))
            },
            label = "OtaSheetModeTransition",
        ) { activeMode ->
            when (activeMode) {
                OtaSheetMode.VERSION_OVERVIEW ->
                    VersionOverviewContent(
                        installedVersion = controller.installedVersion,
                        state = controller.state,
                        onRefresh = { controller.refresh(force = true) },
                        onViewUpdate = { controller.showPrompt() },
                        onOpenReleases = { openExternalUrl(context, RELEASES_FALLBACK_URL) },
                        onOpenSupport = onOpenSupport,
                        onClose = onDismiss,
                    )

                OtaSheetMode.UPDATE_PROMPT ->
                    UpdatePromptContent(
                        controller = controller,
                        onOpenUrl = { url -> openExternalUrl(context, url) },
                        onSnooze = {
                            appPrefs.snoozeOtaUntil(System.currentTimeMillis() + OTA_SNOOZE_DURATION_MS)
                            onDismiss()
                        },
                        onClose = onDismiss,
                    )
            }
        }
    }
}

@Composable
private fun VersionOverviewContent(
    installedVersion: String,
    state: OtaSheetState,
    onRefresh: () -> Unit,
    onViewUpdate: () -> Unit,
    onOpenReleases: () -> Unit,
    onOpenSupport: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    val rowCount = if (onOpenSupport != null) 3 else 2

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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AsyncImage(
                model = R.drawable.icon,
                contentDescription = "Auriya",
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .size(64.dp)
                        .clip(HeroAppShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Auriya",
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = installedVersion,
                        style =
                            ExpTitleTypography.displayMedium.copy(
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Black,
                            ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.ota_channel_stable),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        AnimatedContent(
            targetState = state,
            contentKey = { it::class },
            transitionSpec = {
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec())
                    .togetherWith(fadeOut(animationSpec = motionScheme.defaultEffectsSpec()))
            },
            label = "OverviewStatusCard",
        ) { status ->
            OverviewStatusCard(
                state = status,
                onViewUpdate = onViewUpdate,
                onRetry = onRefresh,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.ota_actions_heading),
                style = MaterialTheme.typography.titleSmall,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                OverviewActionRow(
                    title = stringResource(R.string.ota_action_check_again),
                    subtitle = stringResource(R.string.ota_subtitle_github),
                    shape = itemShapeFor(0, rowCount),
                    onClick = onRefresh,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }

                OverviewActionRow(
                    title = stringResource(R.string.ota_action_view_github),
                    subtitle = stringResource(R.string.ota_action_view_github_sub),
                    shape = itemShapeFor(1, rowCount),
                    onClick = onOpenReleases,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_github),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }

                if (onOpenSupport != null) {
                    OverviewActionRow(
                        title = stringResource(R.string.ota_action_support_dev),
                        subtitle = stringResource(R.string.ota_action_support_dev_sub),
                        shape = itemShapeFor(2, rowCount),
                        onClick = {
                            onClose()
                            onOpenSupport()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocalCafe,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        FilledTonalButton(
            onClick = onClose,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        ) {
            Text(
                text = stringResource(R.string.ota_action_done),
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun OverviewStatusCard(
    state: OtaSheetState,
    onViewUpdate: () -> Unit,
    onRetry: () -> Unit,
) {
    when (state) {
        OtaSheetState.Checking -> {
            Surface(
                shape = CardXlShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AuriyaLoadingIndicator(size = 28.dp)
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

        is OtaSheetState.UpToDate -> {
            Surface(
                shape = CardXlShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_overview_latest_label),
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.ota_title_up_to_date),
                        style =
                            ExpTitleTypography.titleMedium.copy(
                                fontSize = 26.sp,
                                fontWeight = FontWeight.ExtraBold,
                            ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.ota_up_to_date_body, state.installedVersion),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        is OtaSheetState.Available -> {
            Surface(
                shape = CardXlShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ota_title_available),
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "v${state.release.version}",
                            style =
                                ExpTitleTypography.titleMedium.copy(
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Button(
                        onClick = onViewUpdate,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ota_action_view_update),
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        is OtaSheetState.CheckFailed -> {
            Surface(
                shape = CardXlShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(24.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ota_error_headline),
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    FilledTonalButton(
                        onClick = onRetry,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp),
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

        else -> Unit
    }
}

@Composable
private fun OverviewActionRow(
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    badgeIcon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .size(40.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, ActionBadgeShape),
            ) {
                badgeIcon()
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun UpdatePromptContent(
    controller: OtaSheetController,
    onOpenUrl: (String) -> Unit,
    onSnooze: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val motionScheme = MaterialTheme.motionScheme
    val currentState = controller.state

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(72.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, MaterialShapes.Scallop12),
        ) {
            Icon(
                imageVector = Icons.Filled.SystemUpdateAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(30.dp),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.ota_title_available),
                style =
                    ExpTitleTypography.titleMedium.copy(
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                    ),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            if (currentState is OtaSheetState.Available) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "v${currentState.installedVersion} -> v${currentState.release.version}",
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }

        AnimatedContent(
            targetState = currentState,
            contentKey = { it::class },
            transitionSpec = {
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec())
                    .togetherWith(fadeOut(animationSpec = motionScheme.defaultEffectsSpec()))
            },
            label = "PromptStateTransition",
        ) { s ->
            when (s) {
                is OtaSheetState.Available ->
                    UpdatePromptAvailableBody(
                        available = s,
                        onPrimaryClick = { controller.installPrimary(context, s, onOpenUrl) },
                        onApkOnlyClick =
                            s.secondaryApk?.let { apk ->
                                { controller.installApkAsset(context, s, apk) }
                            },
                        onOpenReleasePage = { onOpenUrl(s.release.htmlUrl) },
                        onSnooze = onSnooze,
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
                        onLater = onClose,
                    )

                OtaSheetState.ApkInstallerOpened ->
                    OtaApkOpenedCard(onClose = onClose)

                else -> Unit
            }
        }
    }
}

@Composable
private fun UpdatePromptAvailableBody(
    available: OtaSheetState.Available,
    onPrimaryClick: () -> Unit,
    onApkOnlyClick: (() -> Unit)?,
    onOpenReleasePage: () -> Unit,
    onSnooze: () -> Unit,
) {
    val release = available.release
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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

        Spacer(modifier = Modifier.height(4.dp))

        val primaryLabelRes =
            when (available.primaryTarget) {
                is OtaTarget.ModuleZip -> R.string.ota_action_flash_module
                is OtaTarget.ManagerApk -> R.string.ota_action_install_apk
                is OtaTarget.BrowserRelease -> R.string.ota_action_view_github
            }

        Button(
            onClick = onPrimaryClick,
            shape = CircleShape,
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

        if (onApkOnlyClick != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onApkOnlyClick,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_action_apk_only),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalButton(
                    onClick = onOpenReleasePage,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_action_github),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            FilledTonalButton(
                onClick = onOpenReleasePage,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_view_github),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        TextButton(
            onClick = onSnooze,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.ota_action_later),
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                        .size(46.dp)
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
                    shape = CircleShape,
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
                    shape = CircleShape,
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
                shape = CircleShape,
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
