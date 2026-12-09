package dev.auriya.app.ui.home.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.ui.components.ExpressiveList
import dev.auriya.app.ui.components.bouncyClickable
import dev.auriya.app.ui.components.monetCardColor
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.GoogleSansRounded
import dev.auriya.app.viewmodel.SystemInfo

@Composable
fun SystemMetricsList(
    systemInfo: SystemInfo,
    modifier: Modifier = Modifier,
) {
    val rows =
        remember(systemInfo) {
            listOf(
                MetricRow(Icons.Outlined.Android, "Android", systemInfo.androidVersion),
                MetricRow(Icons.Outlined.Speed, "Chipset", systemInfo.chipset),
                MetricRow(Icons.Outlined.Settings, "Kernel", systemInfo.kernel),
            )
        }
    Column(modifier = modifier) {
        HomeSectionHeader(title = stringResource(R.string.home_system_metrics))
        ExpressiveList(
            count = rows.size,
            cornerLarge = 28.dp,
            gap = 3.dp,
            containerColor = monetCardColor(tintRatio = 0.18f),
        ) { i ->
            MetricRowItem(rows[i])
        }
    }
}

@Composable
fun HomeSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = AuriyaTokens.padding.smaller, bottom = AuriyaTokens.padding.smaller),
    )
}

data class MetricRow(
    val icon: ImageVector,
    val label: String,
    val value: String,
)

@Composable
fun MetricRowItem(
    row: MetricRow,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(36.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = row.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(
            text = row.label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = row.value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HomeLinkIcon(
    iconPainter: Painter?,
    iconVector: ImageVector?,
    containerColor: Color,
    onContainerColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        modifier = Modifier.size(36.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            when {
                iconPainter != null ->
                    Icon(
                        painter = iconPainter,
                        contentDescription = null,
                        tint = onContainerColor,
                        modifier = Modifier.size(18.dp),
                    )
                iconVector != null ->
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = onContainerColor,
                        modifier = Modifier.size(18.dp),
                    )
            }
        }
    }
}

@Composable
fun HomeLinkRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconPainter: Painter? = null,
    iconVector: ImageVector? = null,
    containerColor: Color = MaterialTheme.colorScheme.tertiaryContainer,
    onContainerColor: Color = MaterialTheme.colorScheme.onTertiaryContainer,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
) {
    Surface(
        shape = shape,
        color = monetCardColor(tintRatio = 0.18f),
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .bouncyClickable(onClick = onClick),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HomeLinkIcon(
                iconPainter = iconPainter,
                iconVector = iconVector,
                containerColor = containerColor,
                onContainerColor = onContainerColor,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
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
