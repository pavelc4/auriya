package dev.auriya.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.ui.theme.GoogleSansRounded

const val KOFI_SUPPORT_URL = "https://ko-fi.com/P6I12C1POZ"
const val GITHUB_SPONSORS_URL = "https://github.com/sponsors/Pavelc4"
const val GITHUB_REPO_URL = "https://github.com/pavelc4/auriya"

private val TopRowShape = itemShapeFor(0, 3)
private val MiddleRowShape = itemShapeFor(1, 3)
private val BottomRowShape = itemShapeFor(2, 3)
private val BadgeShape = RoundedCornerShape(14.dp)

@Composable
fun SupportActionsGroup(
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        SupportActionRow(
            title = stringResource(R.string.about_kofi_title),
            subtitle = stringResource(R.string.about_kofi_sub),
            shape = TopRowShape,
            badgeShape = MaterialShapes.PixelCircle,
            badgeColor = MaterialTheme.colorScheme.tertiaryContainer,
            onClick = { onOpenUrl(KOFI_SUPPORT_URL) },
        ) {
            Icon(
                imageVector = Icons.Filled.LocalCafe,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(24.dp),
            )
        }
        SupportActionRow(
            title = stringResource(R.string.about_sponsors_title),
            subtitle = stringResource(R.string.about_sponsors_sub),
            shape = MiddleRowShape,
            badgeShape = BadgeShape,
            badgeColor = MaterialTheme.colorScheme.secondaryContainer,
            onClick = { onOpenUrl(GITHUB_SPONSORS_URL) },
        ) {
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(22.dp),
            )
        }
        SupportActionRow(
            title = stringResource(R.string.about_star_title),
            subtitle = stringResource(R.string.about_star_sub),
            shape = BottomRowShape,
            badgeShape = BadgeShape,
            badgeColor = MaterialTheme.colorScheme.primaryContainer,
            onClick = { onOpenUrl(GITHUB_REPO_URL) },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_github),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun SupportActionRow(
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
    badgeShape: Shape,
    badgeColor: Color,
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
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .size(48.dp)
                        .background(badgeColor, badgeShape),
            ) {
                badgeIcon()
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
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

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
