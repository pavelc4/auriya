package dev.auriya.app.ui.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.data.update.OtaSheetState
import dev.auriya.app.data.update.OtaTarget
import dev.auriya.app.data.update.ReleaseAsset
import dev.auriya.app.data.update.formatBytes
import dev.auriya.app.ui.components.AuriyaLoadingIndicator
import dev.auriya.app.ui.components.LinearWavyProgress
import dev.auriya.app.ui.components.monetCardColor
import dev.auriya.app.ui.components.monetTonalButtonColors
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.ExpTitleTypography
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlin.math.roundToInt

private val OtaCardShape = RoundedCornerShape(AuriyaTokens.rounding.xl)
private val OtaLargeCardShape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased)
private val OtaIconShape = RoundedCornerShape(AuriyaTokens.rounding.medium)
private val OtaActionIconShape = RoundedCornerShape(AuriyaTokens.rounding.medium)

@Composable
internal fun OtaOverviewStatusCard(
    installedVersion: String,
    state: OtaSheetState,
    onViewUpdate: () -> Unit,
    onRetry: () -> Unit,
) {
    when (state) {
        OtaSheetState.Checking -> {
            Surface(
                shape = OtaCardShape,
                color = monetCardColor(tintRatio = 0.16f),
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
                shape = OtaCardShape,
                color = monetCardColor(tintRatio = 0.18f),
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
                        style = ExpTitleTypography.titleLarge,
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
                shape = OtaCardShape,
                color = monetCardColor(tintRatio = 0.20f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f).widthIn(min = 144.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ota_title_available),
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        // Git-based builds can advance without changing the semantic version.
                        val release = state.release
                        Text(
                            text =
                                if (release.version == installedVersion && release.versionCode != null) {
                                    "v${release.version} (${release.versionCode})"
                                } else {
                                    "v${release.version}"
                                },
                            style = ExpTitleTypography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Button(
                        onClick = onViewUpdate,
                        shape = MaterialTheme.shapes.extraLarge,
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
                shape = OtaCardShape,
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
                        shape = MaterialTheme.shapes.large,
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

        is OtaSheetState.Downloading,
        is OtaSheetState.Verifying,
        is OtaSheetState.Flashing,
        is OtaSheetState.RebootRequired,
        OtaSheetState.ApkInstallerOpened,
            -> Unit
    }
}

@Composable
internal fun OtaOverviewActionRow(
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    badgeIcon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = monetCardColor(tintRatio = 0.16f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(40.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, OtaActionIconShape),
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
                )
            }
        }
    }
}

@Composable
internal fun OtaReleaseNotesCard(markdown: String) {
    Surface(
        shape = OtaCardShape,
        color = monetCardColor(tintRatio = 0.16f),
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
            if (markdown.isNotBlank()) {
                ReleaseNotesContent(markdown = markdown)
            } else {
                Text(
                    text = stringResource(R.string.ota_changelog_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun OtaErrorCard(message: String) {
    Surface(
        shape = OtaLargeCardShape,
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
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
internal fun OtaAvailableContent(
    available: OtaSheetState.Available,
    onPrimaryClick: () -> Unit,
    onApkOnlyClick: (() -> Unit)?,
    onOpenReleasePage: () -> Unit,
    onSnooze: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OtaReleaseNotesCard(markdown = available.release.changelog)
        OtaTargetAssetCard(target = available.primaryTarget)
        available.errorMessage?.let { message -> OtaErrorCard(message) }
        Spacer(modifier = Modifier.height(4.dp))

        val primaryLabelRes =
            when (available.primaryTarget) {
                is OtaTarget.ModuleZip -> R.string.ota_action_flash_module
                is OtaTarget.ManagerApk -> R.string.ota_action_install_apk
                is OtaTarget.BrowserRelease -> R.string.ota_action_view_github
            }
        Button(
            onClick = onPrimaryClick,
            shape = MaterialTheme.shapes.extraLarge,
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
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onApkOnlyClick,
                    shape = MaterialTheme.shapes.large,
                    colors = monetTonalButtonColors(),
                    modifier = Modifier.weight(1f).widthIn(min = 140.dp).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_action_apk_only),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                    )
                }
                FilledTonalButton(
                    onClick = onOpenReleasePage,
                    shape = MaterialTheme.shapes.large,
                    colors = monetTonalButtonColors(),
                    modifier = Modifier.weight(1f).widthIn(min = 140.dp).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_action_github),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        } else {
            FilledTonalButton(
                onClick = onOpenReleasePage,
                shape = MaterialTheme.shapes.large,
                colors = monetTonalButtonColors(),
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
internal fun OtaTargetAssetCard(target: OtaTarget) {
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
        shape = OtaLargeCardShape,
        color = monetCardColor(tintRatio = 0.16f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .size(40.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, OtaIconShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Inventory2,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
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
internal fun OtaDownloadingCard(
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
        shape = OtaLargeCardShape,
        color = monetCardColor(tintRatio = 0.16f),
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
            LinearWavyProgress(progress = progress, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun OtaStepCard(text: String) {
    Surface(
        shape = OtaLargeCardShape,
        color = monetCardColor(tintRatio = 0.16f),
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
internal fun OtaRebootRequiredCard(
    version: String,
    onReboot: () -> Unit,
    onLater: () -> Unit,
) {
    Surface(
        shape = OtaCardShape,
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
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = monetTonalButtonColors(),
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
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    shape = MaterialTheme.shapes.extraLarge,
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
internal fun OtaApkInstallerOpenedCard(onClose: () -> Unit) {
    Surface(
        shape = OtaCardShape,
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
                shape = MaterialTheme.shapes.extraLarge,
                colors = monetTonalButtonColors(),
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
