package dev.auriya.app.ui.update

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auriya.app.R
import dev.auriya.app.data.update.UpdateChannel
import dev.auriya.app.ui.components.AuriyaDragHandle
import dev.auriya.app.ui.components.AuriyaModalBottomSheet
import dev.auriya.app.ui.components.ExpressiveTypoHeroCard
import dev.auriya.app.ui.components.ExpressiveSelectableCard
import dev.auriya.app.ui.components.LocalCardCornerDp
import dev.auriya.app.ui.components.rememberExpandedSheetState
import dev.auriya.app.ui.theme.AuriyaTokens

@Composable
fun UpdateChannelBottomSheet(
    selected: UpdateChannel,
    onSelect: (UpdateChannel) -> Unit,
    onDismiss: () -> Unit,
    dismissible: Boolean = true,
    sheetState: SheetState = rememberExpandedSheetState(),
) {
    AuriyaModalBottomSheet(
        onDismissRequest = { if (dismissible) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(
            topStart = AuriyaTokens.rounding.extraLarge,
            topEnd = AuriyaTokens.rounding.extraLarge,
        ),
        dragHandle = { AuriyaDragHandle() },
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = dismissible),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ExpressiveTypoHeroCard(
                modifier = Modifier.clip(RoundedCornerShape(LocalCardCornerDp.current)),
                topKineticText = if (selected == UpdateChannel.STABLE) "STABLE" else "NIGHTLY",
                bottomKineticText = "UPDATE CHANNEL",
                marqueeFontSize = 44.sp,
                stageContainerColor = MaterialTheme.colorScheme.primaryContainer,
                stageContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Text(
                    text = stringResource(R.string.update_channel_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.update_channel_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                shape = RoundedCornerShape(LocalCardCornerDp.current),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(
                                if (selected == UpdateChannel.STABLE) {
                                    R.string.update_channel_stable
                                } else {
                                    R.string.update_channel_nightly
                                },
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(
                                if (selected == UpdateChannel.STABLE) {
                                    R.string.update_channel_stable_benefit
                                } else {
                                    R.string.update_channel_nightly_benefit
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f),
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.update_channel_build_type),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(UpdateChannel.STABLE, UpdateChannel.NIGHTLY).forEachIndexed { index, channel ->
                    val isSelected = selected == channel
                    val corner by animateDpAsState(
                        targetValue = if (isSelected) {
                            LocalCardCornerDp.current
                        } else {
                            (LocalCardCornerDp.current * 0.75f).coerceAtLeast(12.dp)
                        },
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                        label = "update-channel-corner-$index",
                    )
                    ExpressiveSelectableCard(
                        selected = isSelected,
                        onClick = { onSelect(channel) },
                        title = stringResource(
                            if (channel == UpdateChannel.STABLE) R.string.update_channel_stable
                            else R.string.update_channel_nightly,
                        ),
                        subtitle = stringResource(
                            if (channel == UpdateChannel.STABLE) R.string.update_channel_stable_benefit
                            else R.string.update_channel_nightly_benefit,
                        ),
                        leadingIcon = Icons.Filled.SystemUpdateAlt,
                        shape = RoundedCornerShape(corner),
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                }
            }
            FilledTonalButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_done),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
