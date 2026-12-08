package dev.auriya.app.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.update.OtaCheckState
import dev.auriya.app.data.update.OtaInstallState
import dev.auriya.app.data.update.OtaUpdateManager
import dev.auriya.app.data.update.ReleaseUpdate
import dev.auriya.app.data.update.formatBytes
import dev.auriya.app.data.update.isSafeGithubUrl
import dev.auriya.app.ui.components.AuriyaDragHandle
import dev.auriya.app.ui.components.AuriyaLoadingIndicator
import dev.auriya.app.ui.components.LinearWavyProgress
import dev.auriya.app.ui.components.MaterialShapes
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.ExpTitleTypography
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val RELEASES_FALLBACK_URL = "https://github.com/pavelc4/auriya/releases/latest"

@Composable
fun OtaUpdateBottomSheet(
    onDismiss: () -> Unit,
    initialAvailable: OtaCheckState.Available? = null,
    forceCheck: Boolean = false,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateManager = remember(context) { OtaUpdateManager.getInstance(context) }
    val appPrefs = remember(context) { AppPrefs.getInstance(context) }
    val motionScheme = MaterialTheme.motionScheme

    var checkState by remember(initialAvailable) {
        mutableStateOf<OtaCheckState>(initialAvailable ?: OtaCheckState.Checking)
    }
    var installState by remember { mutableStateOf<OtaInstallState>(OtaInstallState.Idle) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val isBusy =
        installState is OtaInstallState.Downloading ||
            installState is OtaInstallState.Verifying ||
            installState is OtaInstallState.Flashing

    fun runCheck(force: Boolean) {
        if (isBusy) return
        checkState = OtaCheckState.Checking
        installState = OtaInstallState.Idle
        scope.launch {
            checkState = updateManager.checkForUpdates(force = force)
        }
    }

    LaunchedEffect(initialAvailable, forceCheck) {
        if (initialAvailable == null) {
            runCheck(force = forceCheck)
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !isBusy),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        dragHandle = { AuriyaDragHandle() },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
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
            OtaSheetHeader(checkState = checkState)

            AnimatedContent(
                targetState = checkState,
                transitionSpec = {
                    fadeIn(animationSpec = motionScheme.defaultEffectsSpec())
                        .togetherWith(fadeOut(animationSpec = motionScheme.defaultEffectsSpec()))
                },
                label = "OtaCheckStateContent",
            ) { state ->
                when (state) {
                    OtaCheckState.Idle,
                    OtaCheckState.Checking,
                    -> OtaCheckingCard()

                    is OtaCheckState.UpToDate ->
                        OtaUpToDateCard(
                            installedVersion = state.installedVersion,
                            onCheckAgain = { runCheck(force = true) },
                            onOpenReleases = { openExternalUrl(context, RELEASES_FALLBACK_URL) },
                            onClose = onDismiss,
                        )

                    is OtaCheckState.Error ->
                        OtaErrorCard(
                            message = state.message,
                            onRetry = { runCheck(force = true) },
                            onOpenReleases = { openExternalUrl(context, RELEASES_FALLBACK_URL) },
                        )

                    is OtaCheckState.Available ->
                        OtaAvailableContent(
                            available = state,
                            installState = installState,
                            isBusy = isBusy,
                            onFlashModule = { release ->
                                activeJob?.cancel()
                                activeJob =
                                    scope.launch {
                                        updateManager.downloadAndInstallModule(release).collect { next ->
                                            installState = next
                                        }
                                    }
                            },
                            onInstallApk = { release ->
                                activeJob?.cancel()
                                activeJob =
                                    scope.launch {
                                        updateManager.downloadAndInstallApk(release).collect { next ->
                                            installState = next
                                        }
                                    }
                            },
                            onReboot = {
                                scope.launch {
                                    updateManager.rebootDevice()
                                }
                            },
                            onOpenReleasePage = { url -> openExternalUrl(context, url) },
                            onSnooze = {
                                appPrefs.setSnoozedUpdateTag(state.release.tagName)
                                onDismiss()
                            },
                            onClose = onDismiss,
                        )
                }
            }
        }
    }
}

@Composable
private fun OtaSheetHeader(checkState: OtaCheckState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = MaterialShapes.Cookie9,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.SystemUpdateAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val titleText =
                when (checkState) {
                    is OtaCheckState.Available -> stringResource(R.string.ota_title_available)
                    is OtaCheckState.UpToDate -> stringResource(R.string.ota_title_up_to_date)
                    is OtaCheckState.Error -> stringResource(R.string.ota_title_error)
                    OtaCheckState.Idle,
                    OtaCheckState.Checking,
                    -> stringResource(R.string.ota_title_checking)
                }
            Text(
                text = titleText,
                style = ExpTitleTypography.titleMedium,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (checkState is OtaCheckState.Available) {
                Text(
                    text = "v${checkState.installedVersion} -> v${checkState.release.version}",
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
        shape = RoundedCornerShape(AuriyaTokens.rounding.xl),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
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
            shape = RoundedCornerShape(AuriyaTokens.rounding.xl),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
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
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
            shape = RoundedCornerShape(AuriyaTokens.rounding.xl),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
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
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
private fun OtaAvailableContent(
    available: OtaCheckState.Available,
    installState: OtaInstallState,
    isBusy: Boolean,
    onFlashModule: (ReleaseUpdate) -> Unit,
    onInstallApk: (ReleaseUpdate) -> Unit,
    onReboot: () -> Unit,
    onOpenReleasePage: (String) -> Unit,
    onSnooze: () -> Unit,
    onClose: () -> Unit,
) {
    val release = available.release
    val canFlashModule = available.hasRoot && release.moduleZip != null
    val primaryAsset = if (canFlashModule) release.moduleZip else (release.managerApk ?: release.moduleZip)
    val motionScheme = MaterialTheme.motionScheme

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            shape = RoundedCornerShape(AuriyaTokens.rounding.xl),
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

        if (primaryAsset != null) {
            Surface(
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.icon),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp)),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = primaryAsset.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val modeLabel =
                            if (canFlashModule) {
                                stringResource(R.string.ota_package_mode_module)
                            } else {
                                stringResource(R.string.ota_package_mode_apk)
                            }
                        val sizeText = formatBytes(primaryAsset.sizeBytes)
                        val meta = if (sizeText.isNotEmpty()) "$modeLabel · $sizeText" else modeLabel
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = installState !is OtaInstallState.Idle,
            enter = fadeIn(motionScheme.defaultEffectsSpec()) + expandVertically(motionScheme.defaultSpatialSpec()),
            exit = fadeOut(motionScheme.defaultEffectsSpec()) + shrinkVertically(motionScheme.defaultSpatialSpec()),
        ) {
            OtaInstallStatusBlock(
                installState = installState,
                onReboot = onReboot,
                onRebootLater = onClose,
                onClose = onClose,
            )
        }

        if (installState !is OtaInstallState.RebootRequired && installState !is OtaInstallState.ApkInstallerOpened) {
            val primaryLabel =
                when {
                    isBusy -> stringResource(R.string.ota_installing_busy)
                    canFlashModule -> stringResource(R.string.ota_action_flash_module)
                    release.managerApk != null -> stringResource(R.string.ota_action_install_apk)
                    else -> stringResource(R.string.ota_action_view_github)
                }

            Button(
                onClick = {
                    when {
                        canFlashModule -> onFlashModule(release)
                        release.managerApk != null -> onInstallApk(release)
                        else -> onOpenReleasePage(release.htmlUrl)
                    }
                },
                enabled = !isBusy,
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 20.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Text(
                    text = primaryLabel,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canFlashModule && release.managerApk != null) {
                    FilledTonalButton(
                        onClick = { onInstallApk(release) },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
                    onClick = { onOpenReleasePage(release.htmlUrl) },
                    enabled = !isBusy,
                    shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
                    enabled = !isBusy,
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

        Spacer(modifier = Modifier.height(2.dp))
    }
}

@Composable
private fun OtaInstallStatusBlock(
    installState: OtaInstallState,
    onReboot: () -> Unit,
    onRebootLater: () -> Unit,
    onClose: () -> Unit,
) {
    when (installState) {
        OtaInstallState.Idle -> Unit

        is OtaInstallState.Downloading -> {
            Surface(
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val percent = (installState.progress * 100f).roundToInt().coerceIn(0, 100)
                    val downloadedText = formatBytes(installState.downloadedBytes)
                    val totalText = formatBytes(installState.totalBytes)
                    val progressDesc =
                        if (totalText.isNotEmpty() && downloadedText.isNotEmpty()) {
                            "$downloadedText / $totalText ($percent%)"
                        } else {
                            stringResource(R.string.ota_downloading_simple)
                        }
                    Text(
                        text = progressDesc,
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    LinearWavyProgress(
                        progress = installState.progress,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        OtaInstallState.Verifying -> {
            OtaProgressStepCard(text = stringResource(R.string.ota_verifying_sha256))
        }

        is OtaInstallState.Flashing -> {
            OtaProgressStepCard(
                text = stringResource(R.string.ota_flashing_module, installState.managerName),
            )
        }

        is OtaInstallState.RebootRequired -> {
            Surface(
                shape = RoundedCornerShape(AuriyaTokens.rounding.xl),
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
                                text = stringResource(R.string.ota_reboot_required_title, installState.version),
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
                            onClick = onRebootLater,
                            shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
                            shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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

        OtaInstallState.ApkInstallerOpened -> {
            Surface(
                shape = RoundedCornerShape(AuriyaTokens.rounding.xl),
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
                        shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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

        is OtaInstallState.Failed -> {
            Surface(
                shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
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
                        text = installState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun OtaProgressStepCard(text: String) {
    Surface(
        shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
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
