package dev.auriya.app.ui.components

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** Blends neutral surface elevation with the active Monet primary container role. */
@Composable
fun monetCardColor(tintRatio: Float = 0.20f): Color =
    lerp(
        MaterialTheme.colorScheme.surfaceContainerHigh,
        MaterialTheme.colorScheme.primaryContainer,
        tintRatio.coerceIn(0f, 1f),
    )

/** Returns Monet-tinted tonal button colors instead of flat neutral gray containers. */
@Composable
fun monetTonalButtonColors(): ButtonColors =
    ButtonDefaults.filledTonalButtonColors(
        containerColor =
            lerp(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.surfaceContainerHigh,
                0.20f,
            ),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    )
