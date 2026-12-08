package dev.auriya.app.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.update.OTA_SNOOZE_DURATION_MS
import dev.auriya.app.data.update.OtaSheetState
import dev.auriya.app.data.update.OtaUpdateManager
import dev.auriya.app.data.update.isSafeGithubUrl
import dev.auriya.app.ui.components.AuriyaDragHandle
import dev.auriya.app.ui.components.ExpressiveTypoHeroCard
import dev.auriya.app.ui.components.itemShapeFor
import dev.auriya.app.ui.components.monetTonalButtonColors
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.ExpTitleTypography
import dev.auriya.app.ui.theme.GoogleSansRounded

private const val RELEASES_FALLBACK_URL = "https://github.com/pavelc4/auriya/releases/latest"

private val SheetTopShape = RoundedCornerShape(topStart = AuriyaTokens.rounding.extraLarge, topEnd = AuriyaTokens.rounding.extraLarge)
private val SecondaryButtonShape = RoundedCornerShape(AuriyaTokens.rounding.large)

@Composable
fun OtaUpdateBottomSheet(
    onDismiss: () -> Unit,
    initialAvailable: OtaSheetState.Available? = null,
    mode: OtaSheetMode = OtaSheetMode.VERSION_OVERVIEW,
    forceCheck: Boolean = false,
    previewPrompt: Boolean = false,
    onOpenSupport: (() -> Unit)? = null,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateManager = remember(context) { OtaUpdateManager.getInstance(context) }
    val appPrefs = remember(context) { AppPrefs.getInstance(context) }
    val controller =
        remember(updateManager, scope, initialAvailable, mode, previewPrompt) {
            OtaSheetController(updateManager, scope, initialAvailable, mode, previewPrompt)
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
        ExpressiveTypoHeroCard(
            topKineticText = stringResource(R.string.hero_kinetic_ota_overview_top),
            bottomKineticText = stringResource(R.string.hero_kinetic_ota_overview_bottom),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${stringResource(R.string.ota_installed_version_label)} v$installedVersion",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
            OtaOverviewStatusCard(
                installedVersion = installedVersion,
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
                OtaOverviewActionRow(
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

                OtaOverviewActionRow(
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
                    OtaOverviewActionRow(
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
            shape = SecondaryButtonShape,
            colors = monetTonalButtonColors(),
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
private fun UpdatePromptContent(
    controller: OtaSheetController,
    onOpenUrl: (String) -> Unit,
    onSnooze: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val motionScheme = MaterialTheme.motionScheme
    val currentState = controller.state
    val heroTitle =
        when (currentState) {
            OtaSheetState.Checking -> stringResource(R.string.ota_checking_message)
            is OtaSheetState.UpToDate -> stringResource(R.string.ota_title_up_to_date)
            is OtaSheetState.CheckFailed -> stringResource(R.string.ota_error_headline)
            is OtaSheetState.Available -> stringResource(R.string.ota_title_available)
            else -> stringResource(R.string.app_name)
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val topKinetic =
            if (currentState is OtaSheetState.Available) {
                stringResource(R.string.hero_kinetic_ota_prompt_top)
            } else {
                stringResource(R.string.hero_kinetic_ota_checking_top)
            }
        ExpressiveTypoHeroCard(
            topKineticText = topKinetic,
            bottomKineticText = stringResource(R.string.hero_kinetic_ota_prompt_bottom),
        ) {
            Text(
                text = heroTitle,
                style = ExpTitleTypography.displayMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (currentState is OtaSheetState.Available) {
                Text(
                    text =
                        stringResource(
                            R.string.ota_version_update_sub,
                            currentState.release.version,
                            currentState.installedVersion,
                        ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                    OtaAvailableContent(
                        available = s,
                        onPrimaryClick = { controller.installPrimary(context, s, onOpenUrl) },
                        onApkOnlyClick =
                            s.secondaryApk?.let { apk ->
                                { controller.installApkAsset(context, s, apk) }
                            },
                        onOpenReleasePage = { onOpenUrl(s.release.htmlUrl) },
                        onSnooze = onSnooze,
                    )

                OtaSheetState.Checking ->
                    OtaStepCard(text = stringResource(R.string.ota_checking_sub))

                is OtaSheetState.UpToDate, is OtaSheetState.CheckFailed ->
                    OtaOverviewStatusCard(
                        installedVersion = controller.installedVersion,
                        state = s,
                        onViewUpdate = { controller.showPrompt() },
                        onRetry = { controller.refresh(force = true) },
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
                    OtaRebootRequiredCard(
                        version = s.version,
                        onReboot = { controller.reboot() },
                        onLater = onClose,
                    )

                OtaSheetState.ApkInstallerOpened ->
                    OtaApkInstallerOpenedCard(onClose = onClose)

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
