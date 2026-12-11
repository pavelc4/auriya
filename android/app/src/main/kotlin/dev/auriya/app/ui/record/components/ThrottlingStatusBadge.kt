package dev.auriya.app.ui.record.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import dev.auriya.app.R
import dev.auriya.app.data.stats.ThrottlingStatus
import dev.auriya.app.ui.components.StatusBadge
import dev.auriya.app.ui.components.StatusTone

internal fun ThrottlingStatus.labelRes(): Int = when (this) {
    ThrottlingStatus.ACTIVE -> R.string.record_throttling_active
    ThrottlingStatus.INACTIVE -> R.string.record_throttling_inactive
    ThrottlingStatus.UNAVAILABLE -> R.string.record_thermal_unavailable
}

@Composable
internal fun ThrottlingStatus.color(): Color = when (this) {
    ThrottlingStatus.ACTIVE -> MaterialTheme.colorScheme.error
    ThrottlingStatus.INACTIVE -> MaterialTheme.colorScheme.primary
    ThrottlingStatus.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun ThrottlingStatusBadge(
    status: ThrottlingStatus,
    modifier: Modifier = Modifier,
) {
    StatusBadge(
        label = stringResource(status.labelRes()),
        tone = when (status) {
            ThrottlingStatus.ACTIVE -> StatusTone.ERROR
            ThrottlingStatus.INACTIVE -> StatusTone.PRIMARY
            ThrottlingStatus.UNAVAILABLE -> StatusTone.OUTLINE
        },
        modifier = modifier,
    )
}
